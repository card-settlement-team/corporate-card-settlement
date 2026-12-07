package com.cardsettlement.recon.service;

import java.time.Clock;
import java.time.LocalDate;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.cardsettlement.common.trace.TraceIdFilter;

/**
 * 매일 아침 전날 이체를 은행 내역과 대사. 시연은 API로 바로 실행.
 */
@Component
@ConditionalOnProperty(name = "recon.bank-transfer.schedule-enabled", havingValue = "true", matchIfMissing = true)
public class BankTransferReconScheduler {

    private static final Logger log = LoggerFactory.getLogger(BankTransferReconScheduler.class);
    private static final String BATCH = "BATCH";

    private final BankTransferReconService reconService;
    private final Clock clock;

    public BankTransferReconScheduler(BankTransferReconService reconService, Clock clock) {
        this.reconService = reconService;
        this.clock = clock;
    }

    @Scheduled(cron = "0 0 9 * * *", zone = "Asia/Seoul")
    public void reconcileYesterday() {
        LocalDate yesterday = LocalDate.now(clock).minusDays(1);
        MDC.put(TraceIdFilter.MDC_KEY, TraceIdFilter.newTraceId());
        try {
            reconService.reconcile(yesterday.toString(), BATCH);
        } catch (RuntimeException e) {
            // 실패해도 다음 날 다시 돌지 않음. 재무가 API로 다시 실행
            log.warn("전날 이체 대사 실패 이체일={}", yesterday, e);
        } finally {
            MDC.remove(TraceIdFilter.MDC_KEY);
        }
    }
}
