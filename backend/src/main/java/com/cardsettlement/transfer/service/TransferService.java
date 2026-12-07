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
import com.cardsettlement.transfer.domain.TransferUpdate;
import com.cardsettlement.transfer.dto.TransferDetailResponse;
import com.cardsettlement.transfer.dto.TransferExecuteRequest;
import com.cardsettlement.transfer.dto.TransferExecuteResponse;
import com.cardsettlement.transfer.dto.TransferItemResponse;
import com.cardsettlement.transfer.dto.TransferListResponse;
import com.cardsettlement.transfer.dto.TransferPreviewResponse;
import com.cardsettlement.transfer.mapper.PaymentTransferMapper;

/**
 * 카드 대금 이체 생성과 조회. 확정된 달의 카드사별 청구 총액으로 이체를 만들고, 이체 행이 커밋된 뒤에만 은행을 부름.
 */
@Service
public class TransferService {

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
     * 이체 실행. 같은 Idempotency-Key 재요청은 처음 응답(202)을 그대로 돌려주고 이체를 다시 만들지 않음.
     */
    public ResponseEntity<?> execute(IdempotencyRequest request, TransferExecuteRequest body) {
        return idempotencyExecutor.execute(request,
                () -> ResponseEntity.status(HttpStatus.ACCEPTED).body(create(body.billingMonth(), request.loginId())));
    }

    /**
     * 확정 실행의 청구 총액으로 카드사별 이체를 REQUESTED까지 만듦. 금액은 요청으로 받지 않음.
     * 호출한 쪽 트랜잭션에서 돌고, 은행 요청은 그 트랜잭션이 커밋된 뒤 다른 스레드에서 함.
     */
    TransferExecuteResponse create(String billingMonth, String loginId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("이체 생성은 트랜잭션 안에서만");
        }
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
                transferIds.add(insertRequested(target, month, now, loginId));
            }
        } catch (DuplicateKeyException e) {
            // 같은 달을 먼저 만든 요청이 커밋되면 (카드사, 청구월) UNIQUE 위반. 이 요청은 통째로 롤백
            throw new BusinessException(ErrorCode.TRANSFER_ALREADY_EXISTS);
        }

        String traceId = TraceIdFilter.currentTraceId();
        // 이체 행이 커밋된 뒤에만 은행 호출. 롤백되면 부르지 않아 기록 없는 이체가 나가지 않음
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                transferDispatcher.dispatch(transferIds, loginId, traceId);
            }
        });
        List<TransferItemResponse> transfers = transferIds.stream()
                .map(id -> TransferItemResponse.of(transferMapper.selectById(id)))
                .toList();
        return new TransferExecuteResponse(month.toString(), transfers);
    }

    public TransferPreviewResponse preview(String month) {
        YearMonth billingMonth = parseMonth(month, "month");
        return TransferPreviewResponse.of(billingMonth, targetsOf(billingMonth));
    }

    public TransferListResponse list(String month) {
        YearMonth billingMonth = parseMonth(month, "month");
        return TransferListResponse.of(transferMapper.selectByMonth(billingMonth.format(MONTH)));
    }

    public TransferDetailResponse detail(String transferNo) {
        PaymentTransfer transfer = transferMapper.selectByTransferNo(transferNo);
        if (transfer == null) {
            throw new BusinessException(ErrorCode.TRANSFER_NOT_FOUND);
        }
        return TransferDetailResponse.of(transfer, transferMapper.selectHistories(transfer.paymentTransferId()));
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

    private long insertRequested(TransferTarget target, YearMonth month, LocalDateTime now, String loginId) {
        long transferId = transferMapper.nextPaymentTransferId();
        String transferNo = transferNo(now.toLocalDate(), transferId);
        transferMapper.insertTransfer(transferId, transferNo, target, month.format(MONTH),
                transferProperties.withdrawBankCode(), transferProperties.withdrawAccountNo(), loginId);
        insertHistory(transferId, TransferHistory.CREATE, null, PaymentTransfer.PENDING, now, loginId);

        TransferUpdate requested = new TransferUpdate(transferId, PaymentTransfer.PENDING, 0, PaymentTransfer.REQUESTED,
                0, null, null, now, null, null, null, null, loginId);
        if (transferMapper.updateState(requested) != 1) {
            throw new IllegalStateException("방금 만든 이체를 요청 상태로 바꾸지 못함 transferNo=" + transferNo);
        }
        insertHistory(transferId, TransferHistory.REQUEST, PaymentTransfer.PENDING, PaymentTransfer.REQUESTED, now,
                loginId);
        return transferId;
    }

    private void insertHistory(long transferId, String eventType, String from, String to, LocalDateTime at,
                               String by) {
        transferMapper.insertHistory(new TransferHistory(transferId, eventType, from, to, null, null, null, null,
                TraceIdFilter.currentTraceId(), at, by));
    }

    // PT + 요청일 + 일련번호 6자리. 일련번호는 이체 ID에서 따와 서버가 여러 번 불려도 겹치지 않음
    static String transferNo(LocalDate requestedOn, long transferId) {
        return "PT" + requestedOn.format(DATE) + String.format("%06d", transferId % 1_000_000);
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
