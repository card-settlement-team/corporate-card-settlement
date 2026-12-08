package com.cardsettlement.transfer.service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.trace.TraceIdFilter;
import com.cardsettlement.transfer.domain.BankResult;
import com.cardsettlement.transfer.domain.PaymentTransfer;
import com.cardsettlement.transfer.domain.TransferHistory;
import com.cardsettlement.transfer.dto.TransferItemResponse;
import com.cardsettlement.transfer.mapper.PaymentTransferMapper;
import com.cardsettlement.transfer.service.TransferTransitions.Event;
import com.cardsettlement.transfer.service.TransferTransitions.Transition;

/**
 * 카드 대금 이체의 은행 호출과 응답 불명 처리. 요청 결과 반영, 처리 중 이체 재조회·재전송, [다시 조회], 남은 요청 복구.
 * 은행 호출은 DB 트랜잭션 밖에서 하고, 상태 변경과 이력은 한 트랜잭션.
 */
@Service
public class TransferProcessingService {

    private static final Logger log = LoggerFactory.getLogger(TransferProcessingService.class);
    private static final String BATCH = "BATCH";
    private static final int DUE_LIMIT = 100;
    // 은행 호출은 연결 2초 + 응답 3초 안에 끝남. 1분 넘게 REQUESTED면 결과 반영이 끊긴 것
    static final Duration REQUESTED_STALE_AFTER = Duration.ofMinutes(1);

    private final PaymentTransferMapper transferMapper;
    private final BankTransferClient bankClient;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public TransferProcessingService(PaymentTransferMapper transferMapper, BankTransferClient bankClient,
                                     PlatformTransactionManager transactionManager, Clock clock) {
        this.transferMapper = transferMapper;
        this.bankClient = bankClient;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /**
     * REQUESTED로 커밋된 이체를 은행에 요청하고 응답을 반영. 이미 다른 처리가 상태를 바꿨으면 부르지 않음.
     */
    public void request(long transferId, String requestedBy) {
        PaymentTransfer transfer = transactionTemplate.execute(status -> transferMapper.selectById(transferId));
        if (transfer == null || !PaymentTransfer.REQUESTED.equals(transfer.transferStatus())) {
            return;
        }
        BankResult result = bankClient.request(transfer);
        PaymentTransfer after = apply(TransferTransitions.afterRequest(transfer, result, now(), requestedBy));
        log.info("이체 요청 transferNo={} 결과={} http={} 상태={}", transfer.transferNo(), result.kind(),
                result.httpStatus(), after.transferStatus());
    }

    /**
     * 다음 재조회 시각이 지난 처리 중 이체를 재조회. 한 건이 실패해도 나머지는 계속함.
     */
    public int inquireDue() {
        List<Long> ids = transactionTemplate.execute(status -> transferMapper.selectDueInquiries(now(), DUE_LIMIT));
        for (Long id : ids) {
            try {
                inquire(id);
            } catch (RuntimeException e) {
                log.warn("이체 재조회 실패 paymentTransferId={}. 다음 주기에 다시", id, e);
            }
        }
        return ids.size();
    }

    private void inquire(long transferId) {
        PaymentTransfer transfer = transactionTemplate.execute(status -> transferMapper.selectById(transferId));
        if (!PaymentTransfer.PROCESSING.equals(transfer.transferStatus()) || transfer.nextInquiryAt().isAfter(now())) {
            return;
        }
        BankResult inquiry = bankClient.inquire(transfer);
        // 은행이 못 받은 요청. 같은 이체번호(멱등키)로 다시 보내므로 이미 처리됐어도 두 번 나가지 않음
        BankResult resend = inquiry.kind() == BankResult.Kind.NOT_FOUND ? bankClient.request(transfer) : null;
        PaymentTransfer after = apply(TransferTransitions.afterInquiry(transfer, inquiry, resend, now(), BATCH));
        log.info("이체 재조회 transferNo={} 차수={} 조회={} 재전송={} 상태={}", transfer.transferNo(),
                transfer.inquiryCount() + 1, inquiry.kind(), resend == null ? null : resend.kind(), after.transferStatus());
    }

    /**
     * [다시 조회]. PROCESSING·MANUAL_CHECK만. 은행 조회가 실패하면 이력만 남기고 502, 상태는 그대로.
     */
    public TransferItemResponse inquireManually(String transferNo, String loginId) {
        PaymentTransfer transfer = transactionTemplate.execute(status -> transferMapper.selectByTransferNo(transferNo));
        if (transfer == null) {
            throw new BusinessException(ErrorCode.TRANSFER_NOT_FOUND);
        }
        if (!transfer.isInquirable()) {
            throw new BusinessException(ErrorCode.TRANSFER_NOT_INQUIRABLE);
        }
        BankResult inquiry = bankClient.inquire(transfer);
        BankResult resend = inquiry.kind() == BankResult.Kind.NOT_FOUND ? bankClient.request(transfer) : null;
        PaymentTransfer after = apply(TransferTransitions.afterManualInquiry(transfer, inquiry, resend, now(), loginId));
        if (inquiry.kind() == BankResult.Kind.UNKNOWN) {
            throw new BusinessException(ErrorCode.EXTERNAL_CALL_FAILED);
        }
        return TransferItemResponse.of(after, loginId);
    }

    /**
     * 요청 결과를 반영하지 못하고 REQUESTED로 남은 이체를 PROCESSING으로. 서버 기동 때는 전부, 주기마다는 1분 지난 것만.
     */
    public int recoverRequested(LocalDateTime requestedBefore) {
        List<Long> ids = transactionTemplate.execute(status -> transferMapper.selectRequestedIds(requestedBefore));
        for (Long id : ids) {
            PaymentTransfer transfer = transactionTemplate.execute(status -> transferMapper.selectById(id));
            if (PaymentTransfer.REQUESTED.equals(transfer.transferStatus())) {
                apply(TransferTransitions.afterRequestLost(transfer, now(), BATCH));
                log.warn("REQUESTED로 남은 이체를 처리 중으로 transferNo={}", transfer.transferNo());
            }
        }
        return ids.size();
    }

    public int recoverStaleRequested() {
        return recoverRequested(now().minus(REQUESTED_STALE_AFTER));
    }

    /**
     * 상태 변경과 이력을 한 트랜잭션으로. 그 사이 다른 처리가 먼저 상태를 바꿨으면(0건) 상태는 두고
     * 이번 은행 호출만 이력에 남김.
     */
    private PaymentTransfer apply(Transition transition) {
        long transferId = transition.update().paymentTransferId();
        return transactionTemplate.execute(status -> {
            int updated = transferMapper.updateState(transition.update());
            PaymentTransfer current = transferMapper.selectById(transferId);
            boolean applied = updated == 1;
            if (!applied) {
                log.info("이체 상태가 먼저 바뀌어 반영 안 함 transferNo={} 예상={} 현재={}", current.transferNo(),
                        transition.update().fromStatus(), current.transferStatus());
            }
            LocalDateTime occurredAt = now();
            for (Event event : transition.events()) {
                transferMapper.insertHistory(history(transferId, event, applied, current.transferStatus(),
                        occurredAt, transition.update().updatedBy()));
            }
            return current;
        });
    }

    private static TransferHistory history(long transferId, Event event, boolean applied, String currentStatus,
                                           LocalDateTime occurredAt, String by) {
        BankResult result = event.result();
        String from = applied ? event.fromStatus() : currentStatus;
        String to = applied ? event.toStatus() : currentStatus;
        String detail = applied ? event.detail()
                : "다른 처리가 먼저 반영" + (event.detail() == null ? "" : ": " + event.detail());
        return new TransferHistory(transferId, event.eventType(), from, to, event.inquirySeq(),
                result == null ? null : result.httpStatus(), result == null ? null : result.resultCode(), detail,
                TraceIdFilter.currentTraceId(), occurredAt, by);
    }

    // DB TIMESTAMP와 같은 값으로 비교하려고 밀리초로 자름
    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }
}
