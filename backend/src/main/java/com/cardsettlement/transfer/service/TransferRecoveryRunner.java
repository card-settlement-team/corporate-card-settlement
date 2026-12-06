package com.cardsettlement.transfer.service;

import java.time.Clock;
import java.time.LocalDateTime;

import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.cardsettlement.common.trace.TraceIdFilter;

/**
 * 서버 기동 때 REQUESTED로 남은 이체를 처리 중으로 돌려 재조회 대상으로 만듦. 테스트에서는 transfer.recover-on-startup=false.
 */
@Component
@ConditionalOnProperty(name = "transfer.recover-on-startup", havingValue = "true", matchIfMissing = true)
public class TransferRecoveryRunner {

    private final TransferProcessingService processingService;
    private final Clock clock;

    public TransferRecoveryRunner(TransferProcessingService processingService, Clock clock) {
        this.processingService = processingService;
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recover() {
        MDC.put(TraceIdFilter.MDC_KEY, TraceIdFilter.newTraceId());
        try {
            // 메인 서버 1대 가정. 기동 직후에는 은행을 기다리는 요청이 없으므로 시각 조건 없이 전부
            processingService.recoverRequested(LocalDateTime.now(clock));
        } finally {
            MDC.remove(TraceIdFilter.MDC_KEY);
        }
    }
}
