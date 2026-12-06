package com.cardsettlement.closing.batch;

import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

import com.cardsettlement.closing.domain.AllocationTarget;
import com.cardsettlement.closing.mapper.AllocationMapper;
import com.cardsettlement.closing.mapper.ClosingRunMapper;

/**
 * 월 마감 배치. 마감 실행 1건 = JobInstance 1개(closingRunId)라 중단된 실행은 같은 인스턴스로 재시작됨.
 */
@Configuration
public class MonthlyClosingJobConfig {

    public static final String JOB_NAME = "monthlyClosingJob";
    public static final String CLOSING_RUN_ID = "closingRunId";

    @Bean
    public Job monthlyClosingJob(JobRepository jobRepository, Step allocationStep) {
        return new JobBuilder(JOB_NAME, jobRepository)
                .start(allocationStep)
                .build();
    }

    @Bean
    public Step allocationStep(JobRepository jobRepository, PlatformTransactionManager transactionManager,
                               AllocationTargetReader allocationTargetReader, AllocationWriter allocationWriter,
                               @Value("${closing.chunk-size}") int chunkSize) {
        return new StepBuilder("allocationStep", jobRepository)
                .<AllocationTarget, AllocationTarget>chunk(chunkSize, transactionManager)
                .reader(allocationTargetReader)
                .writer(allocationWriter)
                .build();
    }

    @Bean
    @StepScope
    public AllocationTargetReader allocationTargetReader(AllocationMapper allocationMapper,
                                                         ClosingRunMapper closingRunMapper,
                                                         @Value("#{jobParameters['closingRunId']}") Long closingRunId,
                                                         @Value("${closing.chunk-size}") int chunkSize) {
        return new AllocationTargetReader(allocationMapper, closingRunMapper, closingRunId, chunkSize);
    }

    @Bean
    @StepScope
    public AllocationWriter allocationWriter(AllocationMapper allocationMapper, ClosingRunMapper closingRunMapper,
                                             @Value("#{jobParameters['closingRunId']}") Long closingRunId) {
        return new AllocationWriter(allocationMapper, closingRunMapper, closingRunId);
    }
}
