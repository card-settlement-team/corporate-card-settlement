package com.cardsettlement.claim.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.claim.domain.ApproverRow;
import com.cardsettlement.claim.domain.CardTxValidationRow;
import com.cardsettlement.claim.domain.ClaimAllocationRow;
import com.cardsettlement.claim.domain.ClaimHeaderRow;
import com.cardsettlement.claim.domain.ClaimHistoryRow;
import com.cardsettlement.claim.domain.ClaimItemRow;
import com.cardsettlement.claim.domain.MyClaimSummaryRow;
import com.cardsettlement.claim.dto.ApproverPreviewResponse;
import com.cardsettlement.claim.dto.ClaimDetailResponse;
import com.cardsettlement.claim.dto.ClaimSaveRequest;
import com.cardsettlement.claim.dto.MyClaimListResponse;
import com.cardsettlement.claim.mapper.ClaimMapper;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.error.ErrorResponse;
import com.cardsettlement.common.idempotency.IdempotencyExecutor;
import com.cardsettlement.common.idempotency.IdempotencyRequest;

/**
 * 지출결의 작성·수정·상신·삭제·조회·예상 결재자 (CLM-001 ~ CLM-007).
 */
@Service
public class ClaimService {

    static final String WRITER_SPANS_MONTHS_MESSAGE =
            "서로 다른 달의 카드 내역이 담겨 있습니다. 달별로 나눠 결의해 주세요.";
    static final String WRITER_CANCELED_TX_MESSAGE =
            "취소된 카드 내역이 담겨 있습니다. 취소된 내역을 빼고 다시 상신해 주세요.";

    private static final int PURPOSE_MAX_LENGTH = 200;
    private static final int MAX_SIZE = 100;
    private static final Set<String> VALID_STATUSES = Set.of(
            ClaimHeaderRow.DRAFT, ClaimHeaderRow.SUBMITTED, ClaimHeaderRow.APPROVED, ClaimHeaderRow.REJECTED);

    private final ClaimMapper claimMapper;
    private final IdempotencyExecutor idempotencyExecutor;
    private final Clock clock;

    public ClaimService(ClaimMapper claimMapper, IdempotencyExecutor idempotencyExecutor, Clock clock) {
        this.claimMapper = claimMapper;
        this.idempotencyExecutor = idempotencyExecutor;
        this.clock = clock;
    }

    /**
     * CLM-001: DRAFT 결의 생성. Idempotency-Key 필수.
     */
    public ResponseEntity<?> create(long memberId, String loginId, String idempotencyKey, ClaimSaveRequest request) {
        IdempotencyRequest idempotencyRequest = new IdempotencyRequest(
                memberId, loginId, idempotencyKey, "POST", "/api/claims", request);
        return idempotencyExecutor.execute(idempotencyRequest, () -> {
            ValidatedSave validated = validateSaveRequest(memberId, null, request);
            LocalDateTime now = now();
            long claimId = claimMapper.nextClaimId();
            claimMapper.insertClaim(claimId, memberId, idempotencyKey, now, loginId);
            saveItemsAndAllocations(claimId, validated, now, loginId);
            return ResponseEntity.status(HttpStatus.CREATED).body(loadDetail(claimId, memberId));
        });
    }

    /**
     * CLM-002: DRAFT·REJECTED 결의 수정. REJECTED를 수정하면 DRAFT로 전환(이력·반려 사유 유지).
     */
    @Transactional
    public ClaimDetailResponse update(long claimId, long memberId, String loginId, ClaimSaveRequest request) {
        ClaimHeaderRow locked = lockClaim(claimId);
        requireWriter(locked, memberId);
        if (!ClaimHeaderRow.DRAFT.equals(locked.claimStatus())
                && !ClaimHeaderRow.REJECTED.equals(locked.claimStatus())) {
            throw new BusinessException(ErrorCode.CLAIM_NOT_EDITABLE);
        }

        ValidatedSave validated = validateSaveRequest(memberId, claimId, request);
        LocalDateTime now = now();
        claimMapper.deleteClaimItems(claimId);
        claimMapper.deleteClaimAllocations(claimId);
        saveItemsAndAllocations(claimId, validated, now, loginId);
        claimMapper.updateClaimToDraft(claimId, now, loginId);
        return loadDetail(claimId, memberId);
    }

    /**
     * CLM-003: DRAFT 결의 상신. Idempotency-Key 필수.
     */
    public ResponseEntity<?> submit(long claimId, long memberId, String loginId, String idempotencyKey) {
        IdempotencyRequest idempotencyRequest = new IdempotencyRequest(
                memberId, loginId, idempotencyKey, "POST", "/api/claims/" + claimId + "/submit", null);
        return idempotencyExecutor.execute(idempotencyRequest, () -> {
            ClaimHeaderRow locked = lockClaim(claimId);
            requireWriter(locked, memberId);
            if (!ClaimHeaderRow.DRAFT.equals(locked.claimStatus())) {
                throw new BusinessException(ErrorCode.CLAIM_NOT_SUBMITTABLE);
            }

            List<ClaimItemRow> items = claimMapper.selectClaimItems(claimId);
            List<ClaimAllocationRow> allocations = claimMapper.selectClaimAllocations(claimId);
            validateForSubmit(items, allocations);

            ApproverRow approver = claimMapper.selectExpectedApprover(memberId);
            if (approver == null) {
                throw new BusinessException(ErrorCode.APPROVER_NOT_FOUND);
            }

            LocalDateTime submittedAt = now();
            int updated = claimMapper.updateClaimToSubmitted(claimId, approver.memberId(), submittedAt, loginId);
            if (updated == 0) {
                throw new BusinessException(ErrorCode.CLAIM_NOT_SUBMITTABLE);
            }
            claimMapper.insertSubmitHistory(claimId, memberId, submittedAt, loginId);
            return ResponseEntity.ok(loadDetail(claimId, memberId));
        });
    }

    /**
     * CLM-004: 상신 이력이 없는 DRAFT 결의만 물리 삭제(DEC-21).
     */
    @Transactional
    public void delete(long claimId, long memberId) {
        ClaimHeaderRow locked = lockClaim(claimId);
        requireWriter(locked, memberId);
        if (!ClaimHeaderRow.DRAFT.equals(locked.claimStatus()) || claimMapper.existsSubmitHistory(claimId)) {
            throw new BusinessException(ErrorCode.CLAIM_NOT_DELETABLE);
        }
        claimMapper.deleteClaimItems(claimId);
        claimMapper.deleteClaimAllocations(claimId);
        claimMapper.deleteClaim(claimId);
    }

    /**
     * CLM-005: 내 결의 현황.
     */
    @Transactional(readOnly = true)
    public MyClaimListResponse listMyClaims(long memberId, String status, int page, int size) {
        List<ErrorResponse.FieldError> errors = new ArrayList<>();
        String normalizedStatus = normalizeBlank(status);
        if (normalizedStatus != null && !VALID_STATUSES.contains(normalizedStatus)) {
            errors.add(new ErrorResponse.FieldError("status", "올바른 결의 상태가 아닙니다."));
        }
        if (page < 1) {
            errors.add(new ErrorResponse.FieldError("page", "1 이상이어야 합니다."));
        }
        if (size < 1 || size > MAX_SIZE) {
            errors.add(new ErrorResponse.FieldError("size", "1~100 범위여야 합니다."));
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, errors);
        }

        int offset = (page - 1) * size;
        long totalCount = claimMapper.countMyClaims(memberId, normalizedStatus);
        List<MyClaimSummaryRow> rows = totalCount == 0
                ? List.of()
                : claimMapper.selectMyClaims(memberId, normalizedStatus, offset, size);
        return MyClaimListResponse.of(page, size, totalCount, rows);
    }

    /**
     * CLM-006: 결의 상세. 작성자·지정 결재자·FINANCE만 조회 가능.
     */
    @Transactional(readOnly = true)
    public ClaimDetailResponse detail(long claimId, long memberId, boolean isFinance) {
        ClaimHeaderRow header = claimMapper.selectClaimHeader(claimId);
        if (header == null) {
            throw new BusinessException(ErrorCode.CLAIM_NOT_FOUND);
        }
        boolean allowed = header.writerMemberId() == memberId
                || Objects.equals(header.approverMemberId(), memberId)
                || isFinance;
        if (!allowed) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        return assembleDetail(header, memberId);
    }

    /**
     * CLM-007: 현재 조직도 기준 예상 결재자 안내(DEC-20).
     */
    @Transactional(readOnly = true)
    public ApproverPreviewResponse previewApprover(long memberId) {
        return ApproverPreviewResponse.of(claimMapper.selectExpectedApprover(memberId));
    }

    private ClaimHeaderRow lockClaim(long claimId) {
        ClaimHeaderRow locked = claimMapper.selectForUpdate(claimId);
        if (locked == null) {
            throw new BusinessException(ErrorCode.CLAIM_NOT_FOUND);
        }
        return locked;
    }

    private void requireWriter(ClaimHeaderRow claim, long memberId) {
        if (claim.writerMemberId() != memberId) {
            throw new BusinessException(ErrorCode.NOT_CLAIM_WRITER);
        }
    }

    private ValidatedSave validateSaveRequest(long memberId, Long currentClaimId, ClaimSaveRequest request) {
        List<ErrorResponse.FieldError> fieldErrors = new ArrayList<>();
        if (request == null || request.items() == null || request.items().isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST,
                    List.of(new ErrorResponse.FieldError("items", "1건 이상 선택해 주세요.")));
        }

        Set<Long> seenTxIds = new HashSet<>();
        List<Long> txIds = new ArrayList<>();
        Set<String> accountCodesToCheck = new HashSet<>();

        for (int i = 0; i < request.items().size(); i++) {
            ClaimSaveRequest.ItemRequest item = request.items().get(i);
            if (item == null || item.cardTransactionId() == null) {
                fieldErrors.add(new ErrorResponse.FieldError("items[" + i + "].cardTransactionId", "필수입니다."));
                continue;
            }
            if (!seenTxIds.add(item.cardTransactionId())) {
                fieldErrors.add(new ErrorResponse.FieldError("items[" + i + "].cardTransactionId", "중복된 카드 내역입니다."));
            } else {
                txIds.add(item.cardTransactionId());
            }
            String accountCode = normalizeBlank(item.accountCode());
            if (accountCode != null) {
                accountCodesToCheck.add(accountCode);
            }
            if (item.purpose() != null && item.purpose().length() > PURPOSE_MAX_LENGTH) {
                fieldErrors.add(new ErrorResponse.FieldError("items[" + i + "].purpose", "200자 이하로 입력해 주세요."));
            }
        }

        Set<String> deptCodesToCheck = new HashSet<>();
        if (request.allocations() != null) {
            Set<String> seenDepts = new HashSet<>();
            for (int i = 0; i < request.allocations().size(); i++) {
                ClaimSaveRequest.AllocationRequest alloc = request.allocations().get(i);
                if (alloc == null) {
                    fieldErrors.add(new ErrorResponse.FieldError("allocations[" + i + "]", "필수입니다."));
                    continue;
                }
                String deptCode = normalizeBlank(alloc.departmentCode());
                if (deptCode == null) {
                    fieldErrors.add(new ErrorResponse.FieldError("allocations[" + i + "].departmentCode", "필수입니다."));
                } else if (!seenDepts.add(deptCode)) {
                    fieldErrors.add(new ErrorResponse.FieldError("allocations[" + i + "].departmentCode", "중복된 부서입니다."));
                } else {
                    deptCodesToCheck.add(deptCode);
                }
                if (alloc.rate() == null || alloc.rate() < 1 || alloc.rate() > 100) {
                    fieldErrors.add(new ErrorResponse.FieldError("allocations[" + i + "].rate", "1~100 범위여야 합니다."));
                }
            }
        }

        if (!fieldErrors.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, fieldErrors);
        }

        Map<Long, CardTxValidationRow> txMap = new HashMap<>();
        for (CardTxValidationRow row : claimMapper.selectCardTransactionsByIds(txIds)) {
            txMap.put(row.cardTransactionId(), row);
        }

        for (int i = 0; i < request.items().size(); i++) {
            Long txId = request.items().get(i).cardTransactionId();
            CardTxValidationRow row = txMap.get(txId);
            if (row == null) {
                fieldErrors.add(new ErrorResponse.FieldError("items[" + i + "].cardTransactionId", "존재하지 않는 카드 내역입니다."));
            } else if (!"APPROVAL".equals(row.transactionType())) {
                fieldErrors.add(new ErrorResponse.FieldError("items[" + i + "].cardTransactionId", "승인 내역만 결의할 수 있습니다."));
            }
        }

        if (!accountCodesToCheck.isEmpty()) {
            Set<String> validAccounts = new HashSet<>(
                    claimMapper.selectValidExpenseAccountCodes(new ArrayList<>(accountCodesToCheck)));
            for (int i = 0; i < request.items().size(); i++) {
                String code = normalizeBlank(request.items().get(i).accountCode());
                if (code != null && !validAccounts.contains(code)) {
                    fieldErrors.add(new ErrorResponse.FieldError("items[" + i + "].accountCode", "유효한 비용 계정과목이 아닙니다."));
                }
            }
        }

        if (!deptCodesToCheck.isEmpty()) {
            Set<String> validDepts = new HashSet<>(
                    claimMapper.selectValidDepartmentCodes(new ArrayList<>(deptCodesToCheck)));
            for (int i = 0; i < request.allocations().size(); i++) {
                String deptCode = normalizeBlank(request.allocations().get(i).departmentCode());
                if (deptCode != null && !validDepts.contains(deptCode)) {
                    fieldErrors.add(new ErrorResponse.FieldError("allocations[" + i + "].departmentCode", "유효한 부서가 아닙니다."));
                }
            }
        }

        if (!fieldErrors.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, fieldErrors);
        }

        Set<YearMonth> months = new HashSet<>();
        String defaultDepartmentCode = null;
        for (ClaimSaveRequest.ItemRequest item : request.items()) {
            CardTxValidationRow row = txMap.get(item.cardTransactionId());
            if (row.holderMemberId() != memberId) {
                throw new BusinessException(ErrorCode.NOT_CARD_OWNER);
            }
            if (row.claimedByClaimId() != null && !row.claimedByClaimId().equals(currentClaimId)) {
                throw new BusinessException(ErrorCode.CARD_TRANSACTION_ALREADY_CLAIMED);
            }
            if (defaultDepartmentCode == null) {
                defaultDepartmentCode = row.departmentCode();
            }
            months.add(YearMonth.from(row.transactedAt()));
        }

        if (months.size() > 1) {
            throw new BusinessException(ErrorCode.CLAIM_SPANS_MONTHS, WRITER_SPANS_MONTHS_MESSAGE);
        }

        List<NormalizedItem> normalizedItems = request.items().stream()
                .map(i -> new NormalizedItem(
                        i.cardTransactionId(),
                        normalizeBlank(i.accountCode()),
                        normalizeBlank(i.purpose())))
                .toList();

        List<NormalizedAllocation> normalizedAllocations;
        if (request.allocations() == null || request.allocations().isEmpty()) {
            normalizedAllocations = List.of(new NormalizedAllocation(defaultDepartmentCode, 100));
        } else {
            normalizedAllocations = request.allocations().stream()
                    .map(a -> new NormalizedAllocation(a.departmentCode().trim(), a.rate()))
                    .toList();
        }

        return new ValidatedSave(normalizedItems, normalizedAllocations);
    }

    private void saveItemsAndAllocations(long claimId, ValidatedSave validated, LocalDateTime now, String loginId) {
        try {
            for (NormalizedItem item : validated.items()) {
                claimMapper.insertClaimItem(claimId, item.cardTransactionId(), item.accountCode(), item.purpose(), now, loginId);
            }
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.CARD_TRANSACTION_ALREADY_CLAIMED);
        }
        for (NormalizedAllocation alloc : validated.allocations()) {
            claimMapper.insertClaimAllocation(claimId, alloc.departmentCode(), alloc.rate(), now, loginId);
        }
    }

    private void validateForSubmit(List<ClaimItemRow> items, List<ClaimAllocationRow> allocations) {
        List<ErrorResponse.FieldError> fieldErrors = new ArrayList<>();
        if (items.isEmpty()) {
            fieldErrors.add(new ErrorResponse.FieldError("items", "1건 이상 선택해 주세요."));
        }
        for (int i = 0; i < items.size(); i++) {
            ClaimItemRow item = items.get(i);
            if (normalizeBlank(item.accountCode()) == null) {
                fieldErrors.add(new ErrorResponse.FieldError("items[" + i + "].accountCode", "필수입니다."));
            }
            String purpose = normalizeBlank(item.purpose());
            if (purpose == null) {
                fieldErrors.add(new ErrorResponse.FieldError("items[" + i + "].purpose", "필수입니다."));
            } else if (purpose.length() > PURPOSE_MAX_LENGTH) {
                fieldErrors.add(new ErrorResponse.FieldError("items[" + i + "].purpose", "200자 이하로 입력해 주세요."));
            }
        }
        if (!fieldErrors.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, fieldErrors);
        }

        int rateSum = allocations.stream().mapToInt(ClaimAllocationRow::rate).sum();
        if (allocations.isEmpty() || rateSum != 100) {
            throw new BusinessException(ErrorCode.ALLOCATION_RATE_SUM_INVALID);
        }

        if (items.stream().anyMatch(ClaimItemRow::canceled)) {
            throw new BusinessException(ErrorCode.CLAIM_HAS_CANCELED_TRANSACTION, WRITER_CANCELED_TX_MESSAGE);
        }

        Set<YearMonth> months = items.stream()
                .map(item -> YearMonth.from(item.transactedAt()))
                .collect(Collectors.toSet());
        if (months.size() > 1) {
            throw new BusinessException(ErrorCode.CLAIM_SPANS_MONTHS, WRITER_SPANS_MONTHS_MESSAGE);
        }
    }

    private ClaimDetailResponse loadDetail(long claimId, long requesterMemberId) {
        ClaimHeaderRow header = claimMapper.selectClaimHeader(claimId);
        if (header == null) {
            throw new BusinessException(ErrorCode.CLAIM_NOT_FOUND);
        }
        return assembleDetail(header, requesterMemberId);
    }

    private ClaimDetailResponse assembleDetail(ClaimHeaderRow header, long requesterMemberId) {
        List<ClaimItemRow> items = claimMapper.selectClaimItems(header.claimId());
        List<ClaimAllocationRow> allocations = claimMapper.selectClaimAllocations(header.claimId());
        List<ClaimHistoryRow> history = claimMapper.selectClaimHistory(header.claimId());
        return ClaimDetailResponse.of(header, items, allocations, history, requesterMemberId);
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }

    private static String normalizeBlank(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record ValidatedSave(List<NormalizedItem> items, List<NormalizedAllocation> allocations) {
    }

    private record NormalizedItem(long cardTransactionId, String accountCode, String purpose) {
    }

    private record NormalizedAllocation(String departmentCode, int rate) {
    }
}
