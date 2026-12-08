package com.cardsettlement.transfer.service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.error.ErrorResponse;
import com.cardsettlement.common.idempotency.IdempotencyExecutor;
import com.cardsettlement.common.idempotency.IdempotencyRequest;
import com.cardsettlement.common.trace.TraceIdFilter;
import com.cardsettlement.transfer.domain.PaymentTransfer;
import com.cardsettlement.transfer.domain.TransferHistory;
import com.cardsettlement.transfer.domain.TransferTarget;
import com.cardsettlement.transfer.dto.TransferDetailResponse;
import com.cardsettlement.transfer.dto.TransferItemResponse;
import com.cardsettlement.transfer.dto.TransferListResponse;
import com.cardsettlement.transfer.dto.TransferPreviewResponse;
import com.cardsettlement.transfer.dto.TransferRegisterRequest;
import com.cardsettlement.transfer.dto.TransferRegisterResponse;
import com.cardsettlement.transfer.mapper.PaymentTransferMapper;

/**
 * 카드 대금 이체 등록, 승인, 조회. 등록자와 다른 재무 담당자가 승인을 커밋한 뒤에만 은행을 부름.
 */
@Service
public class TransferService {

    private static final Logger log = LoggerFactory.getLogger(TransferService.class);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyyMM");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final PaymentTransferMapper transferMapper;
    private final IdempotencyExecutor idempotencyExecutor;
    private final TransferDispatcher transferDispatcher;
    private final TransferProperties transferProperties;
    private final Clock clock;

    public TransferService(PaymentTransferMapper transferMapper, IdempotencyExecutor idempotencyExecutor,
                           TransferDispatcher transferDispatcher, TransferProperties transferProperties, Clock clock) {
        this.transferMapper = transferMapper;
        this.idempotencyExecutor = idempotencyExecutor;
        this.transferDispatcher = transferDispatcher;
        this.transferProperties = transferProperties;
        this.clock = clock;
    }

    /**
     * 이체 등록. 같은 Idempotency-Key 재요청은 처음 응답(201)을 그대로 돌려주고 이체를 다시 만들지 않음.
     */
    public ResponseEntity<?> register(IdempotencyRequest request, TransferRegisterRequest body) {
        return idempotencyExecutor.execute(request,
                () -> ResponseEntity.status(HttpStatus.CREATED).body(create(body.billingMonth(), request.loginId())));
    }

    /**
     * 확정 실행의 청구 총액으로 카드사별 이체를 승인 대기(PENDING)로 만듦. 금액은 요청으로 받지 않고 은행에는 보내지 않음.
     */
    TransferRegisterResponse create(String billingMonth, String loginId) {
        YearMonth month = parseMonth(billingMonth, "billingMonth");
        List<TransferTarget> targets = targetsOf(month);
        if (targets.stream().anyMatch(target -> target.transferNo() != null)) {
            throw new BusinessException(ErrorCode.TRANSFER_ALREADY_EXISTS);
        }

        LocalDateTime now = now();
        List<Long> transferIds = new ArrayList<>();
        try {
            // 카드사 코드 순으로 넣음. 같은 달 동시 요청이 같은 순서로 UNIQUE 키를 기다려 교착이 생기지 않음
            for (TransferTarget target : targets) {
                transferIds.add(insertPending(target, month, now, loginId));
            }
        } catch (DuplicateKeyException e) {
            // 같은 달을 먼저 만든 요청이 커밋되면 (카드사, 청구월) UNIQUE 위반. 이 요청은 통째로 롤백
            throw new BusinessException(ErrorCode.TRANSFER_ALREADY_EXISTS);
        }

        List<TransferItemResponse> transfers = transferIds.stream()
                .map(id -> TransferItemResponse.of(transferMapper.selectById(id), loginId))
                .toList();
        return new TransferRegisterResponse(month.toString(), transfers);
    }

    /**
     * 이체 승인. 같은 Idempotency-Key 재요청은 처음 응답(202)을 그대로 돌려주고 은행에 다시 보내지 않음.
     */
    public ResponseEntity<?> approve(IdempotencyRequest request, String transferNo) {
        return idempotencyExecutor.execute(request, () -> ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(approveInTransaction(transferNo, request.loginId())));
    }

    /**
     * 등록자가 아닌 재무 담당자만, 승인 대기인 이체만 승인. 검사 순서는 행 잠금 → 404 → 403 → 409.
     * PENDING → REQUESTED와 REQUEST 이력을 호출한 쪽 트랜잭션에 쓰고, 은행 요청은 커밋 뒤 다른 스레드에서 함.
     */
    TransferItemResponse approveInTransaction(String transferNo, String loginId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("이체 승인은 트랜잭션 안에서만");
        }
        // 동시 승인 시 은행 요청 중복 방지. 이체 행 잠근 뒤 상태 재확인
        PaymentTransfer transfer = transferMapper.selectForApproval(transferNo);
        if (transfer == null) {
            throw new BusinessException(ErrorCode.TRANSFER_NOT_FOUND);
        }
        if (transfer.createdBy().equals(loginId)) {
            throw new BusinessException(ErrorCode.SELF_TRANSFER_APPROVAL_NOT_ALLOWED);
        }
        if (!PaymentTransfer.PENDING.equals(transfer.transferStatus())) {
            throw new BusinessException(ErrorCode.TRANSFER_NOT_APPROVABLE);
        }

        long transferId = transfer.paymentTransferId();
        LocalDateTime now = now();
        if (transferMapper.updateApproved(transferId, loginId, now) != 1) {
            throw new IllegalStateException("잠근 이체를 승인하지 못함 transferNo=" + transferNo);
        }
        insertHistory(transferId, TransferHistory.REQUEST, PaymentTransfer.PENDING, PaymentTransfer.REQUESTED, now,
                loginId);

        String traceId = TraceIdFilter.currentTraceId();
        // 승인이 커밋된 뒤에만 은행 호출. 롤백되면 부르지 않아 승인 기록 없는 이체가 나가지 않음
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                // 롤백된 승인이 로그에 남지 않게 커밋 뒤에 기록
                log.info("이체 승인 transferNo={} 등록자={} 승인자={} 금액={}", transferNo, transfer.createdBy(), loginId,
                        transfer.transferAmount());
                transferDispatcher.dispatch(List.of(transferId), loginId, traceId);
            }
        });
        return TransferItemResponse.of(transferMapper.selectById(transferId), loginId);
    }

    public TransferPreviewResponse preview(String month) {
        YearMonth billingMonth = parseMonth(month, "month");
        return TransferPreviewResponse.of(billingMonth, targetsOf(billingMonth));
    }

    public TransferListResponse list(String month, String loginId) {
        YearMonth billingMonth = parseMonth(month, "month");
        return TransferListResponse.of(transferMapper.selectByMonth(billingMonth.format(MONTH)), loginId);
    }

    public TransferDetailResponse detail(String transferNo, String loginId) {
        PaymentTransfer transfer = transferMapper.selectByTransferNo(transferNo);
        if (transfer == null) {
            throw new BusinessException(ErrorCode.TRANSFER_NOT_FOUND);
        }
        List<TransferHistory> histories = transferMapper.selectHistories(transfer.paymentTransferId());
        return TransferDetailResponse.of(transfer, histories, loginId);
    }

    /**
     * 확정된 달만. 확정 뒤에는 전표·청구 내역이 바뀌지 않아 미리보기 금액 = 실행 금액.
     */
    private List<TransferTarget> targetsOf(YearMonth month) {
        String closingMonth = month.format(MONTH);
        Long confirmedRunId = transferMapper.selectConfirmedRunId(closingMonth);
        if (confirmedRunId == null) {
            throw new BusinessException(ErrorCode.CLOSING_NOT_CONFIRMED);
        }
        return transferMapper.selectTargets(confirmedRunId, closingMonth);
    }

    private long insertPending(TransferTarget target, YearMonth month, LocalDateTime now, String loginId) {
        long transferId = transferMapper.nextPaymentTransferId();
        String transferNo = transferNo(now.toLocalDate(), transferId);
        transferMapper.insertTransfer(transferId, transferNo, target, month.format(MONTH),
                transferProperties.withdrawBankCode(), transferProperties.withdrawAccountNo(), loginId);
        insertHistory(transferId, TransferHistory.CREATE, null, PaymentTransfer.PENDING, now, loginId);
        return transferId;
    }

    private void insertHistory(long transferId, String eventType, String from, String to, LocalDateTime at,
                               String by) {
        transferMapper.insertHistory(new TransferHistory(transferId, eventType, from, to, null, null, null, null,
                TraceIdFilter.currentTraceId(), at, by));
    }

    // PT + 등록일 + 일련번호 6자리. 일련번호는 이체 ID에서 따와 서버가 여러 번 불려도 겹치지 않음
    static String transferNo(LocalDate registeredOn, long transferId) {
        return "PT" + registeredOn.format(DATE) + String.format("%06d", transferId % 1_000_000);
    }

    private static YearMonth parseMonth(String value, String field) {
        try {
            return YearMonth.parse(value);
        } catch (DateTimeParseException | NullPointerException e) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST,
                    List.of(new ErrorResponse.FieldError(field, "YYYY-MM 형식으로 입력해 주세요.")));
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }
}
