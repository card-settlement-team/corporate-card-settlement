package com.cardsettlement.transfer.service;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import com.cardsettlement.common.trace.TraceIdFilter;

import jakarta.annotation.PreDestroy;

/**
 * 커밋된 이체의 은행 요청을 별도 스레드로 보냄. 이체 실행 API는 은행 응답을 기다리지 않고 202로 끝남.
 */
@Component
public class TransferDispatcher {

    private static final Logger log = LoggerFactory.getLogger(TransferDispatcher.class);

    private final TransferProcessingService processingService;
    private final ThreadPoolTaskExecutor executor;

    public TransferDispatcher(TransferProcessingService processingService) {
        this.processingService = processingService;
        this.executor = new ThreadPoolTaskExecutor();
        this.executor.setCorePoolSize(2);
        this.executor.setMaxPoolSize(2);
        this.executor.setThreadNamePrefix("transfer-");
        // 종료할 때 은행 응답을 기다리는 요청은 끝내고 내림. 못 끝낸 건은 REQUESTED로 남아 기동 때 복구
        this.executor.setWaitForTasksToCompleteOnShutdown(true);
        this.executor.setAwaitTerminationSeconds(10);
        this.executor.initialize();
    }

    public void dispatch(List<Long> transferIds, String requestedBy, String traceId) {
        for (Long transferId : transferIds) {
            executor.execute(() -> {
                // 이체 실행 요청과 은행 호출 헤더·이력에 같은 traceId
                MDC.put(TraceIdFilter.MDC_KEY, traceId != null ? traceId : TraceIdFilter.newTraceId());
                try {
                    processingService.request(transferId, requestedBy);
                } catch (RuntimeException e) {
                    log.error("이체 요청 처리 실패 paymentTransferId={}. REQUESTED로 남아 1분 뒤 처리 중으로 복구", transferId, e);
                } finally {
                    MDC.remove(TraceIdFilter.MDC_KEY);
                }
            });
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
    }
}
