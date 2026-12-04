package com.cardsettlement.closing.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * closing_run 한 행. 마감월은 YYYYMM. 마지막 처리 전표 ID가 재시작 위치.
 */
public record ClosingRun(
        long closingRunId,
        String closingMonth,
        int runNo,
        String runStatus,
        int targetCount,
        int processedCount,
        Long lastProcessedEntryId,
        BigDecimal allocatedTotalAmount,
        Long jobExecutionId,
        LocalDateTime startedAt,
        LocalDateTime finishedAt) {

    public static final String CLOSING = "CLOSING";
    public static final String CONFIRMED = "CONFIRMED";
    public static final String MISMATCH = "MISMATCH";
    public static final String OPEN = "OPEN";

    public boolean isClosing() {
        return CLOSING.equals(runStatus);
    }
}
