package com.cardsettlement.transfer.service;

import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.cardsettlement.common.trace.TraceIdFilter;

/**
 * 처리 중 이체 재조회 주기 작업. 이체마다 다음 재조회 시각(30초 간격)이 지난 것만 조회.
 * 테스트에서는 transfer.inquiry.schedule-enabled=false로 끄고 시각을 옮겨 직접 부름.
 */
@Component
@ConditionalOnProperty(name = "transfer.inquiry.schedule-enabled", havingValue = "true", matchIfMissing = true)
public class TransferInquiryScheduler {

    private static final Logger log = LoggerFactory.getLogger(TransferInquiryScheduler.class);

    private final TransferProcessingService processingService;

    public TransferInquiryScheduler(TransferProcessingService processingService) {
        this.processingService = processingService;
    }

    // 5초마다 깨어나 시각이 된 이체만 봄. 이체별 간격은 next_inquiry_at이 정함
    @Scheduled(initialDelay = 5, fixedDelay = 5, timeUnit = TimeUnit.SECONDS)
    public void inquire() {
        MDC.put(TraceIdFilter.MDC_KEY, TraceIdFilter.newTraceId());
        try {
            processingService.recoverStaleRequested();
            processingService.inquireDue();
        } catch (RuntimeException e) {
            log.warn("이체 재조회 주기 작업 실패. 다음 주기에 다시", e);
        } finally {
            MDC.remove(TraceIdFilter.MDC_KEY);
        }
    }
}
