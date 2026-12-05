package com.cardsettlement.closing.mapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.closing.domain.ClosingRun;

@Mapper
public interface ClosingRunMapper {

    void lockJournalEntryForClosingStart();

    String selectActiveStatus(@Param("closingMonth") String closingMonth);

    int selectMaxRunNo(@Param("closingMonth") String closingMonth);

    int countEntries(@Param("closingMonth") String closingMonth);

    long nextClosingRunId();

    int insertRun(@Param("closingRunId") long closingRunId, @Param("closingMonth") String closingMonth,
                  @Param("runNo") int runNo, @Param("targetCount") int targetCount,
                  @Param("startedAt") LocalDateTime startedAt, @Param("createdBy") String createdBy);

    ClosingRun selectRun(@Param("closingRunId") long closingRunId);

    List<ClosingRun> selectRuns(@Param("closingMonth") String closingMonth);

    List<ClosingRun> selectClosingRuns();

    int updateJobExecutionId(@Param("closingRunId") long closingRunId, @Param("jobExecutionId") long jobExecutionId,
                             @Param("updatedBy") String updatedBy);

    int updateProgress(@Param("closingRunId") long closingRunId, @Param("lastProcessedEntryId") long lastProcessedEntryId,
                       @Param("processedCount") int processedCount, @Param("allocatedAmount") BigDecimal allocatedAmount,
                       @Param("updatedBy") String updatedBy);

    int countUnallocatedEntries(@Param("closingMonth") String closingMonth);

    int finishRun(@Param("closingRunId") long closingRunId, @Param("runStatus") String runStatus,
                  @Param("finishedAt") LocalDateTime finishedAt, @Param("updatedBy") String updatedBy);
}
