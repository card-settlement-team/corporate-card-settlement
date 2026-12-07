package com.cardsettlement.recon.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.List;

import com.cardsettlement.common.config.ClockConfig;
import com.cardsettlement.recon.domain.ReconItem;
import com.cardsettlement.recon.domain.ReconResultRow;

/**
 * 대사 결과 응답. 청구 대사의 일치·불일치 건수는 SUMMARY 행 기준(카드사 수), 이체 대사는 이체 건수.
 */
public record ReconResultResponse(
        String reconType,
        String baseKey,
        int runNo,
        OffsetDateTime reconciledAt,
        int matchCount,
        int mismatchCount,
        List<Item> items) {

    private static final String BANK_TRANSFER = "BANK_TRANSFER";

    public record Item(String level, String cardCompanyCode, String cardCompanyName, String approvalNo,
                       String transactionType, String transferNo, BigDecimal expectedAmount, BigDecimal actualAmount,
                       BigDecimal differenceAmount, Integer expectedCount, Integer actualCount, String expectedStatus,
                       String actualStatus, boolean matched, String mismatchReason) {
    }

    public static ReconResultResponse ofCardBill(YearMonth month, List<ReconResultRow> rows) {
        List<ReconResultRow> summaries = rows.stream().filter(row -> ReconItem.SUMMARY.equals(row.level())).toList();
        return of(month.toString(), rows, summaries);
    }

    public static ReconResultResponse ofBankTransfer(String date, List<ReconResultRow> rows) {
        return of(date, rows, rows);
    }

    /**
     * 그날 은행 내역도 우리 이체도 없어 남길 행이 없을 때. 회차를 만들지 않음.
     */
    public static ReconResultResponse empty(String date, LocalDateTime reconciledAt) {
        return new ReconResultResponse(BANK_TRANSFER, date, 0, reconciledAt.atZone(ClockConfig.ZONE).toOffsetDateTime(),
                0, 0, List.of());
    }

    private static ReconResultResponse of(String baseKey, List<ReconResultRow> rows, List<ReconResultRow> counted) {
        ReconResultRow first = rows.get(0);
        int matchCount = (int) counted.stream().filter(ReconResultRow::matched).count();
        List<Item> items = rows.stream()
                .map(row -> new Item(row.level(), row.cardCompanyCode(), row.cardCompanyName(), row.approvalNo(),
                        row.transactionType(), row.transferNo(), row.expectedAmount(), row.actualAmount(),
                        row.differenceAmount(), row.expectedCount(), row.actualCount(), row.expectedStatus(),
                        row.actualStatus(), row.matched(), row.mismatchReason()))
                .toList();
        return new ReconResultResponse(first.reconType(), baseKey, first.runNo(),
                first.reconciledAt().atZone(ClockConfig.ZONE).toOffsetDateTime(), matchCount,
                counted.size() - matchCount, items);
    }
}
