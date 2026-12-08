package com.cardsettlement.claim.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.cardsettlement.claim.domain.ApproverRow;
import com.cardsettlement.claim.domain.CardTxValidationRow;
import com.cardsettlement.claim.domain.ClaimAllocationRow;
import com.cardsettlement.claim.domain.ClaimHeaderRow;
import com.cardsettlement.claim.domain.ClaimItemRow;
import com.cardsettlement.claim.dto.ApproverPreviewResponse;
import com.cardsettlement.claim.dto.ClaimDetailResponse;
import com.cardsettlement.claim.dto.ClaimSaveRequest;
import com.cardsettlement.claim.mapper.ClaimMapper;
import com.cardsettlement.common.config.ClockConfig;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.idempotency.IdempotencyExecutor;
import com.cardsettlement.common.idempotency.IdempotencyRequest;

@ExtendWith(MockitoExtension.class)
class ClaimServiceTest {

    private static final long WRITER_ID = 12L;
    private static final String WRITER_LOGIN = "kim.employee";
    private static final String IDEM_KEY = "11111111-1111-4111-8111-111111111111";

    @Mock
    ClaimMapper claimMapper;

    @Mock
    IdempotencyExecutor idempotencyExecutor;

    private ClaimService claimService;

    @BeforeEach
    void setUp() {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-07T06:00:00Z"), ClockConfig.ZONE);
        claimService = new ClaimService(claimMapper, idempotencyExecutor, fixedClock);
    }

    private void stubIdempotencyPassThrough() {
        when(idempotencyExecutor.execute(any(IdempotencyRequest.class), any()))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    Supplier<ResponseEntity<?>> supplier = inv.getArgument(1);
                    return supplier.get();
                });
    }

    @Test
    @DisplayName("CLM-001: 배부 미입력 시 카드 소속 부서 100%로 DRAFT 결의를 생성한다")
    void createWithDefaultAllocation() {
        stubIdempotencyPassThrough();
        ClaimSaveRequest request = new ClaimSaveRequest(
                List.of(new ClaimSaveRequest.ItemRequest(301L, "811", "팀 점심")),
                null);
        when(claimMapper.selectCardTransactionsByIds(List.of(301L))).thenReturn(List.of(
                new CardTxValidationRow(301L, "APPROVAL", WRITER_ID, "D110", LocalDateTime.of(2026, 12, 1, 12, 0), null)));
        when(claimMapper.selectValidExpenseAccountCodes(List.of("811"))).thenReturn(List.of("811"));
        when(claimMapper.nextClaimId()).thenReturn(15L);
        stubDetailQueries(15L, ClaimHeaderRow.DRAFT, null, false);

        ResponseEntity<?> response = claimService.create(WRITER_ID, WRITER_LOGIN, IDEM_KEY, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        LocalDateTime expectedNow = LocalDateTime.of(2026, 12, 7, 15, 0);
        verify(claimMapper).insertClaim(15L, WRITER_ID, IDEM_KEY, expectedNow, WRITER_LOGIN);
        verify(claimMapper).insertClaimAllocation(15L, "D110", 100, expectedNow, WRITER_LOGIN);
        ClaimDetailResponse body = (ClaimDetailResponse) response.getBody();
        assertThat(body.claimId()).isEqualTo(15L);
        assertThat(body.deletable()).isTrue();
    }

    @Test
    @DisplayName("CLM-001: 타인 카드 내역이면 403 NOT_CARD_OWNER")
    void createRejectsOtherOwnersCard() {
        stubIdempotencyPassThrough();
        ClaimSaveRequest request = new ClaimSaveRequest(
                List.of(new ClaimSaveRequest.ItemRequest(301L, null, null)), null);
        when(claimMapper.selectCardTransactionsByIds(List.of(301L))).thenReturn(List.of(
                new CardTxValidationRow(301L, "APPROVAL", 999L, "D110", LocalDateTime.of(2026, 12, 1, 12, 0), null)));

        assertThatThrownBy(() -> claimService.create(WRITER_ID, WRITER_LOGIN, IDEM_KEY, request))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.NOT_CARD_OWNER);
    }

    @Test
    @DisplayName("CLM-001: 다른 결의에 담긴 카드 내역이면 409 CARD_TRANSACTION_ALREADY_CLAIMED")
    void createRejectsAlreadyClaimedTransaction() {
        stubIdempotencyPassThrough();
        ClaimSaveRequest request = new ClaimSaveRequest(
                List.of(new ClaimSaveRequest.ItemRequest(301L, null, null)), null);
        when(claimMapper.selectCardTransactionsByIds(List.of(301L))).thenReturn(List.of(
                new CardTxValidationRow(301L, "APPROVAL", WRITER_ID, "D110", LocalDateTime.of(2026, 12, 1, 12, 0), 77L)));

        assertThatThrownBy(() -> claimService.create(WRITER_ID, WRITER_LOGIN, IDEM_KEY, request))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.CARD_TRANSACTION_ALREADY_CLAIMED);
    }

    @Test
    @DisplayName("CLM-001 (DEC-37): 서로 다른 달의 카드 내역이 섞이면 작성자용 문구로 409 CLAIM_SPANS_MONTHS")
    void createRejectsMultipleMonthsWithWriterMessage() {
        stubIdempotencyPassThrough();
        ClaimSaveRequest request = new ClaimSaveRequest(
                List.of(
                        new ClaimSaveRequest.ItemRequest(301L, null, null),
                        new ClaimSaveRequest.ItemRequest(302L, null, null)),
                null);
        when(claimMapper.selectCardTransactionsByIds(List.of(301L, 302L))).thenReturn(List.of(
                new CardTxValidationRow(301L, "APPROVAL", WRITER_ID, "D110", LocalDateTime.of(2026, 11, 30, 18, 0), null),
                new CardTxValidationRow(302L, "APPROVAL", WRITER_ID, "D110", LocalDateTime.of(2026, 12, 1, 9, 0), null)));

        assertThatThrownBy(() -> claimService.create(WRITER_ID, WRITER_LOGIN, IDEM_KEY, request))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getErrorCode()).isEqualTo(ErrorCode.CLAIM_SPANS_MONTHS);
                    assertThat(be.getDisplayMessage()).isEqualTo(ClaimService.WRITER_SPANS_MONTHS_MESSAGE);
                });
    }

    @Test
    @DisplayName("CLM-002: SUBMITTED 결의 수정 시 409 CLAIM_NOT_EDITABLE")
    void updateRejectsSubmittedClaim() {
        when(claimMapper.selectForUpdate(15L)).thenReturn(
                new ClaimHeaderRow(15L, WRITER_ID, null, 3L, null, ClaimHeaderRow.SUBMITTED, null, null, true, null, null));

        ClaimSaveRequest request = new ClaimSaveRequest(
                List.of(new ClaimSaveRequest.ItemRequest(301L, "811", "수정")), null);

        assertThatThrownBy(() -> claimService.update(15L, WRITER_ID, WRITER_LOGIN, request))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.CLAIM_NOT_EDITABLE);
    }

    @Test
    @DisplayName("CLM-003 (DEC-37): 상신 시 취소된 카드 내역이 있으면 작성자용 문구로 409 CLAIM_HAS_CANCELED_TRANSACTION")
    void submitRejectsCanceledTransactionWithWriterMessage() {
        stubIdempotencyPassThrough();
        when(claimMapper.selectForUpdate(15L)).thenReturn(
                new ClaimHeaderRow(15L, WRITER_ID, null, null, null, ClaimHeaderRow.DRAFT, null, null, false, null, null));
        when(claimMapper.selectClaimItems(15L)).thenReturn(List.of(
                new ClaimItemRow(40L, 301L, LocalDateTime.of(2026, 12, 1, 12, 0), "다온",
                        BigDecimal.valueOf(33000), "811", "복리후생비", "회식", true)));
        when(claimMapper.selectClaimAllocations(15L)).thenReturn(List.of(
                new ClaimAllocationRow("D110", "영업1팀", 100)));

        assertThatThrownBy(() -> claimService.submit(15L, WRITER_ID, WRITER_LOGIN, IDEM_KEY))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getErrorCode()).isEqualTo(ErrorCode.CLAIM_HAS_CANCELED_TRANSACTION);
                    assertThat(be.getDisplayMessage()).isEqualTo(ClaimService.WRITER_CANCELED_TX_MESSAGE);
                });
    }

    @Test
    @DisplayName("CLM-003: 상신 시 배부 비율 합계가 100이 아니면 400 ALLOCATION_RATE_SUM_INVALID")
    void submitRejectsInvalidAllocationSum() {
        stubIdempotencyPassThrough();
        when(claimMapper.selectForUpdate(15L)).thenReturn(
                new ClaimHeaderRow(15L, WRITER_ID, null, null, null, ClaimHeaderRow.DRAFT, null, null, false, null, null));
        when(claimMapper.selectClaimItems(15L)).thenReturn(List.of(
                new ClaimItemRow(40L, 301L, LocalDateTime.of(2026, 12, 1, 12, 0), "다온",
                        BigDecimal.valueOf(33000), "811", "복리후생비", "회식", false)));
        when(claimMapper.selectClaimAllocations(15L)).thenReturn(List.of(
                new ClaimAllocationRow("D110", "영업1팀", 60),
                new ClaimAllocationRow("D120", "영업2팀", 30)));

        assertThatThrownBy(() -> claimService.submit(15L, WRITER_ID, WRITER_LOGIN, IDEM_KEY))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ALLOCATION_RATE_SUM_INVALID);
    }

    @Test
    @DisplayName("CLM-003: 상신 시 결재할 부서장이 없으면 409 APPROVER_NOT_FOUND")
    void submitRejectsWhenApproverMissing() {
        stubIdempotencyPassThrough();
        when(claimMapper.selectForUpdate(15L)).thenReturn(
                new ClaimHeaderRow(15L, WRITER_ID, null, null, null, ClaimHeaderRow.DRAFT, null, null, false, null, null));
        when(claimMapper.selectClaimItems(15L)).thenReturn(List.of(
                new ClaimItemRow(40L, 301L, LocalDateTime.of(2026, 12, 1, 12, 0), "다온",
                        BigDecimal.valueOf(33000), "811", "복리후생비", "회식", false)));
        when(claimMapper.selectClaimAllocations(15L)).thenReturn(List.of(
                new ClaimAllocationRow("D110", "영업1팀", 100)));
        when(claimMapper.selectExpectedApprover(WRITER_ID)).thenReturn(null);

        assertThatThrownBy(() -> claimService.submit(15L, WRITER_ID, WRITER_LOGIN, IDEM_KEY))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.APPROVER_NOT_FOUND);
    }

    @Test
    @DisplayName("CLM-003: 상신 성공 시 결재자를 고정하고 SUBMIT 이력을 기록한다")
    void submitSuccess() {
        stubIdempotencyPassThrough();
        when(claimMapper.selectForUpdate(15L)).thenReturn(
                new ClaimHeaderRow(15L, WRITER_ID, null, null, null, ClaimHeaderRow.DRAFT, null, null, false, null, null));
        when(claimMapper.selectClaimItems(15L)).thenReturn(List.of(
                new ClaimItemRow(40L, 301L, LocalDateTime.of(2026, 12, 1, 12, 0), "다온",
                        BigDecimal.valueOf(33000), "811", "복리후생비", "회식", false)));
        when(claimMapper.selectClaimAllocations(15L)).thenReturn(List.of(
                new ClaimAllocationRow("D110", "영업1팀", 100)));
        when(claimMapper.selectExpectedApprover(WRITER_ID)).thenReturn(new ApproverRow(3L, "김팀장", "팀장"));
        when(claimMapper.updateClaimToSubmitted(eq(15L), eq(3L), any(LocalDateTime.class), eq(WRITER_LOGIN))).thenReturn(1);
        stubDetailQueries(15L, ClaimHeaderRow.SUBMITTED, 3L, true);

        ResponseEntity<?> response = claimService.submit(15L, WRITER_ID, WRITER_LOGIN, IDEM_KEY);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(claimMapper).insertSubmitHistory(eq(15L), eq(WRITER_ID), any(LocalDateTime.class), eq(WRITER_LOGIN));
    }

    @Test
    @DisplayName("CLM-004 (DEC-21): 상신 이력이 있는 DRAFT 결의는 삭제할 수 없고 409 CLAIM_NOT_DELETABLE")
    void deleteRejectsClaimWithSubmitHistory() {
        when(claimMapper.selectForUpdate(15L)).thenReturn(
                new ClaimHeaderRow(15L, WRITER_ID, null, null, null, ClaimHeaderRow.DRAFT, null, null, false, null, null));
        when(claimMapper.existsSubmitHistory(15L)).thenReturn(true);

        assertThatThrownBy(() -> claimService.delete(15L, WRITER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.CLAIM_NOT_DELETABLE);
    }

    @Test
    @DisplayName("CLM-004: 상신 이력이 없는 DRAFT 결의는 항목·배부·결의를 삭제한다")
    void deleteSuccess() {
        when(claimMapper.selectForUpdate(15L)).thenReturn(
                new ClaimHeaderRow(15L, WRITER_ID, null, null, null, ClaimHeaderRow.DRAFT, null, null, false, null, null));
        when(claimMapper.existsSubmitHistory(15L)).thenReturn(false);

        claimService.delete(15L, WRITER_ID);

        verify(claimMapper).deleteClaimItems(15L);
        verify(claimMapper).deleteClaimAllocations(15L);
        verify(claimMapper).deleteClaim(15L);
    }

    @Test
    @DisplayName("CLM-006: 작성자·지정 결재자·FINANCE가 아니면 403 FORBIDDEN")
    void detailRejectsUnauthorizedMember() {
        when(claimMapper.selectClaimHeader(15L)).thenReturn(
                new ClaimHeaderRow(15L, WRITER_ID, "김직원", 3L, "김팀장", ClaimHeaderRow.SUBMITTED,
                        null, null, true, null, LocalDateTime.of(2026, 12, 1, 13, 0)));

        assertThatThrownBy(() -> claimService.detail(15L, 99L, false))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("CLM-006: FINANCE는 타인의 결의 상세도 조회할 수 있고 deletable은 false다")
    void detailAllowsFinance() {
        stubDetailQueries(15L, ClaimHeaderRow.DRAFT, null, false);

        ClaimDetailResponse detail = claimService.detail(15L, 50L, true);

        assertThat(detail.claimId()).isEqualTo(15L);
        assertThat(detail.deletable()).isFalse();
    }

    @Test
    @DisplayName("CLM-007: 예상 결재자가 없으면 approver는 null")
    void previewApproverReturnsNullWhenAbsent() {
        when(claimMapper.selectExpectedApprover(anyLong())).thenReturn(null);

        ApproverPreviewResponse response = claimService.previewApprover(1L);

        assertThat(response.approver()).isNull();
    }

    private void stubDetailQueries(long claimId, String status, Long approverId, boolean hasSubmitHistory) {
        when(claimMapper.selectClaimHeader(claimId)).thenReturn(
                new ClaimHeaderRow(claimId, WRITER_ID, "김직원", approverId, approverId == null ? null : "김팀장",
                        status, null, null, hasSubmitHistory, null, LocalDateTime.of(2026, 12, 1, 13, 0)));
        when(claimMapper.selectClaimItems(claimId)).thenReturn(List.of(
                new ClaimItemRow(40L, 301L, LocalDateTime.of(2026, 12, 1, 12, 0), "한식당 다온",
                        BigDecimal.valueOf(33000), "811", "복리후생비", "팀 점심", false)));
        when(claimMapper.selectClaimAllocations(claimId)).thenReturn(List.of(
                new ClaimAllocationRow("D110", "영업1팀", 100)));
        when(claimMapper.selectClaimHistory(claimId)).thenReturn(List.of());
    }
}
