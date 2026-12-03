package com.cardsettlement.card.service;

import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.cardsettlement.card.dto.CollectResult;
import com.cardsettlement.common.external.ExternalCallException;
import com.cardsettlement.common.trace.TraceIdFilter;

/**
 * 카드 내역 5분 주기 수신. 테스트에서는 card.collect.schedule-enabled=false로 끔.
 */
@Component
@ConditionalOnProperty(name = "card.collect.schedule-enabled", havingValue = "true", matchIfMissing = true)
public class CardTransactionCollectScheduler {

    private static final Logger log = LoggerFactory.getLogger(CardTransactionCollectScheduler.class);
    private static final String BATCH = "BATCH";

    private final CardTransactionCollectService collectService;

    public CardTransactionCollectScheduler(CardTransactionCollectService collectService) {
        this.collectService = collectService;
    }

    // fixedDelay: 앞 수신이 끝난 뒤 5분. 카드사 응답이 늦어도 같은 서버 안에서 수신이 겹치지 않음
    @Scheduled(initialDelay = 1, fixedDelay = 5, timeUnit = TimeUnit.MINUTES)
    public void collect() {
        // 요청이 없는 작업이라 traceId를 직접 만듦. 카드사 호출 헤더와 로그에 같은 값
        MDC.put(TraceIdFilter.MDC_KEY, TraceIdFilter.newTraceId());
        try {
            CollectResult result = collectService.collect(BATCH);
            log.info("카드 내역 수신 from={} to={} 받음={} 저장={} 중복={}", result.requestedFrom(), result.requestedTo(),
                    result.receivedCount(), result.savedCount(), result.duplicateCount());
        } catch (ExternalCallException e) {
            // 저장한 것이 없으므로 다음 주기에 같은 구간을 다시 조회
            log.warn("카드 내역 수신 실패 status={}. 다음 주기에 다시 조회", e.getHttpStatus(), e);
        } finally {
            MDC.remove(TraceIdFilter.MDC_KEY);
        }
    }
}
