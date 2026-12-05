package com.cardsettlement.recon.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.List;

import com.cardsettlement.common.config.ClockConfig;
import com.cardsettlement.recon.domain.ReconItem;
import com.cardsettlement.recon.domain.ReconResultRow;

/**
 * 대사 결과(API-RCN-001). 일치·불일치 건수는 SUMMARY 행 기준(카드사 수).
 */
public record ReconResultResponse(
        String reconType,
        String baseKey,
        int runNo,
        OffsetDateTime reconciledAt,
        int matchCount,
        int mismatchCount,
        List<Item> items) {

    public record Item(String level, String cardCompanyCode, String cardCompanyName, String approvalNo,
                       String transactionType, String transferNo, BigDecimal expectedAmount, BigDecimal actualAmount,
                       BigDecimal differenceAmount, Integer expectedCount, Integer actualCount, String expectedStatus,
                       String actualStatus, boolean matched, String mismatchReason) {
    }

    public static ReconResultResponse ofCardBill(YearMonth month, List<ReconResultRow> rows) {
        ReconResultRow first = rows.get(0);
        List<ReconResultRow> summaries = rows.stream().filter(row -> ReconItem.SUMMARY.equals(row.level())).toList();
        int matchCount = (int) summaries.stream().filter(ReconResultRow::matched).count();
        List<Item> items = rows.stream()
                .map(row -> new Item(row.level(), row.cardCompanyCode(), row.cardCompanyName(), row.approvalNo(),
                        row.transactionType(), row.transferNo(), row.expectedAmount(), row.actualAmount(),
                        row.differenceAmount(), row.expectedCount(), row.actualCount(), row.expectedStatus(),
                        row.actualStatus(), row.matched(), row.mismatchReason()))
                .toList();
        return new ReconResultResponse(first.reconType(), month.toString(), first.runNo(),
                first.reconciledAt().atZone(ClockConfig.ZONE).toOffsetDateTime(), matchCount,
                summaries.size() - matchCount, items);
    }
}
