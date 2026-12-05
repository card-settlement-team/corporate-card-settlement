package com.cardsettlement.closing.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.List;

import com.cardsettlement.closing.domain.ClosingRun;
import com.cardsettlement.common.config.ClockConfig;

/**
 * 월 마감 상태. 실행이 없으면 OPEN. 청구 대사 요약은 최근 실행이 대사를 마치기 전(CLOSING)이면 null.
 */
public record ClosingStatusResponse(
        String closingMonth,
        String status,
        LatestRun latestRun,
        CardBillRecon cardBillRecon,
        List<PreviousRun> runs) {

    public record LatestRun(long closingRunId, int runNo, int targetCount, int processedCount,
                            BigDecimal allocatedTotalAmount, OffsetDateTime startedAt, OffsetDateTime finishedAt) {
    }

    public record CardBillRecon(int matchCount, int mismatchCount) {
    }

    public record PreviousRun(int runNo, String status, OffsetDateTime startedAt, OffsetDateTime finishedAt) {
    }

    /**
     * runs는 최근 회차 순. 첫 행이 최근 실행이고 나머지가 이전 실행. cardBillRecon은 최근 실행의 대사 요약.
     */
    public static ClosingStatusResponse of(YearMonth month, List<ClosingRun> runs, CardBillRecon cardBillRecon) {
        if (runs.isEmpty()) {
            return new ClosingStatusResponse(month.toString(), ClosingRun.OPEN, null, null, List.of());
        }
        ClosingRun latest = runs.get(0);
        LatestRun latestRun = new LatestRun(latest.closingRunId(), latest.runNo(), latest.targetCount(),
                latest.processedCount(), latest.allocatedTotalAmount(), toOffset(latest.startedAt()),
                toOffset(latest.finishedAt()));
        List<PreviousRun> previous = runs.subList(1, runs.size()).stream()
                .map(run -> new PreviousRun(run.runNo(), run.runStatus(), toOffset(run.startedAt()),
                        toOffset(run.finishedAt())))
                .toList();
        return new ClosingStatusResponse(month.toString(), latest.runStatus(), latestRun, cardBillRecon, previous);
    }

    private static OffsetDateTime toOffset(LocalDateTime at) {
        return at == null ? null : at.atZone(ClockConfig.ZONE).toOffsetDateTime();
    }
}
