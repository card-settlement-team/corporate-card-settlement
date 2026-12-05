package com.cardsettlement.closing.batch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobExecutionListener;

import com.cardsettlement.common.trace.TraceIdFilter;

/**
 * 배치 스레드에 traceId를 심음. 마감 요청 API·배치 로그·카드사 호출 헤더를 같은 값으로 이어 찾으려는 것.
 */
public class ClosingTraceListener implements JobExecutionListener {

    private static final Logger log = LoggerFactory.getLogger(ClosingTraceListener.class);

    @Override
    public void beforeJob(JobExecution jobExecution) {
        // MDC는 스레드 단위라 요청 스레드 값이 배치 스레드로 넘어오지 않음 → Job 파라미터로 전달
        String traceId = jobExecution.getJobParameters().getString(MonthlyClosingJobConfig.TRACE_ID);
        MDC.put(TraceIdFilter.MDC_KEY, traceId != null ? traceId : TraceIdFilter.newTraceId());
        log.info("마감 배치 시작 closingRunId={} jobExecutionId={}",
                jobExecution.getJobParameters().getLong(MonthlyClosingJobConfig.CLOSING_RUN_ID), jobExecution.getId());
    }

    @Override
    public void afterJob(JobExecution jobExecution) {
        log.info("마감 배치 종료 closingRunId={} status={} exit={}",
                jobExecution.getJobParameters().getLong(MonthlyClosingJobConfig.CLOSING_RUN_ID),
                jobExecution.getStatus(), jobExecution.getExitStatus().getExitCode());
        MDC.remove(TraceIdFilter.MDC_KEY);
    }
}
