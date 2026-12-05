package com.cardsettlement.closing.batch;

import java.time.Clock;
import java.time.LocalDateTime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.batch.core.launch.support.TaskExecutorJobLauncher;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.stereotype.Component;

import com.cardsettlement.closing.mapper.ClosingRunMapper;
import com.cardsettlement.common.trace.TraceIdFilter;

/**
 * 마감 실행을 배치로 띄움. 요청 스레드는 실행만 만들고 바로 돌아감(API 202).
 */
@Component
public class ClosingJobLauncher {

    private static final Logger log = LoggerFactory.getLogger(ClosingJobLauncher.class);
    private static final String BATCH = "BATCH";

    private final Job monthlyClosingJob;
    private final JobRepository jobRepository;
    private final JobExplorer jobExplorer;
    private final ClosingRunMapper closingRunMapper;
    private final Clock clock;
    private final TaskExecutorJobLauncher jobLauncher;

    public ClosingJobLauncher(Job monthlyClosingJob, JobRepository jobRepository, JobExplorer jobExplorer,
                              ClosingRunMapper closingRunMapper, Clock clock) throws Exception {
        this.monthlyClosingJob = monthlyClosingJob;
        this.jobRepository = jobRepository;
        this.jobExplorer = jobExplorer;
        this.closingRunMapper = closingRunMapper;
        this.clock = clock;
        this.jobLauncher = new TaskExecutorJobLauncher();
        this.jobLauncher.setJobRepository(jobRepository);
        this.jobLauncher.setTaskExecutor(new SimpleAsyncTaskExecutor("closing-"));
        this.jobLauncher.afterPropertiesSet();
    }

    public JobExecution launch(long closingRunId) {
        JobParameters parameters = new JobParametersBuilder()
                .addLong(MonthlyClosingJobConfig.CLOSING_RUN_ID, closingRunId)
                // 식별 파라미터가 아니라 재시작해도 같은 JobInstance. 기동 시 재시작은 새 값
                .addString(MonthlyClosingJobConfig.TRACE_ID, traceId(), false)
                .toJobParameters();
        JobExecution execution;
        try {
            execution = jobLauncher.run(monthlyClosingJob, parameters);
        } catch (Exception e) {
            throw new IllegalStateException("마감 배치 시작 실패 closingRunId=" + closingRunId, e);
        }
        closingRunMapper.updateJobExecutionId(closingRunId, execution.getId(), BATCH);
        return execution;
    }

    /**
     * 마지막 실행이 끝까지 돌았으면 다시 띄우지 않음. 서버가 죽어 STARTED로 남은 실행은 FAILED로 바꾼 뒤 재시작.
     */
    public JobExecution relaunch(long closingRunId, Long lastJobExecutionId) {
        if (lastJobExecutionId != null) {
            JobExecution last = jobExplorer.getJobExecution(lastJobExecutionId);
            if (last != null && last.getStatus() == BatchStatus.COMPLETED) {
                return last;
            }
            if (last != null && last.isRunning()) {
                // 서버가 하나라 기동 직후 도는 실행은 없음. STARTED로 두면 재시작이 '이미 실행 중'으로 거부됨
                markFailed(last);
            }
        }
        log.info("마감 배치 재시작 closingRunId={} 이전 실행={}", closingRunId, lastJobExecutionId);
        return launch(closingRunId);
    }

    private static String traceId() {
        String current = TraceIdFilter.currentTraceId();
        return current != null ? current : TraceIdFilter.newTraceId();
    }

    private void markFailed(JobExecution execution) {
        LocalDateTime now = LocalDateTime.now(clock);
        for (StepExecution step : execution.getStepExecutions()) {
            if (step.getStatus().isRunning()) {
                step.setStatus(BatchStatus.FAILED);
                step.setExitStatus(ExitStatus.FAILED);
                step.setEndTime(now);
                jobRepository.update(step);
            }
        }
        execution.setStatus(BatchStatus.FAILED);
        execution.setExitStatus(ExitStatus.FAILED);
        execution.setEndTime(now);
        jobRepository.update(execution);
    }
}
