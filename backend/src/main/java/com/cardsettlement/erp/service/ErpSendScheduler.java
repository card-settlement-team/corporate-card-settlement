package com.cardsettlement.erp.service;

import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.cardsettlement.common.trace.TraceIdFilter;

/**
 * ERP 전송 주기 작업. 10초마다 아웃박스를 읽어 보냄.
 * 테스트에서는 erp.outbox.schedule-enabled=false로 끄고 시각을 옮겨 직접 부름.
 */
@Component
@ConditionalOnProperty(name = "erp.outbox.schedule-enabled", havingValue = "true", matchIfMissing = true)
public class ErpSendScheduler {

    private static final Logger log = LoggerFactory.getLogger(ErpSendScheduler.class);

    private final ErpSendService erpSendService;

    public ErpSendScheduler(ErpSendService erpSendService) {
        this.erpSendService = erpSendService;
    }

    @Scheduled(initialDelay = 10, fixedDelay = 10, timeUnit = TimeUnit.SECONDS)
    public void send() {
        MDC.put(TraceIdFilter.MDC_KEY, TraceIdFilter.newTraceId());
        try {
            erpSendService.sendDue();
        } catch (RuntimeException e) {
            log.warn("ERP 전송 주기 작업 실패. 다음 주기에 다시", e);
        } finally {
            MDC.remove(TraceIdFilter.MDC_KEY);
        }
    }
}
