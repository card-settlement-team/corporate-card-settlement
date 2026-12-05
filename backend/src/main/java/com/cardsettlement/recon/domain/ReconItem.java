package com.cardsettlement.recon.domain;

import java.math.BigDecimal;

/**
 * 청구 대사 결과 한 줄(recon_result의 대사 값 부분). 한쪽에만 있으면 없는 쪽 금액·건수는 null.
 */
public record ReconItem(
        String level,
        String cardCompanyCode,
        String approvalNo,
        String transactionType,
        BigDecimal expectedAmount,
        BigDecimal actualAmount,
        BigDecimal differenceAmount,
        Integer expectedCount,
        Integer actualCount,
        String matchYn,
        String mismatchReason) {

    public static final String SUMMARY = "SUMMARY";
    public static final String DETAIL = "DETAIL";

    public static final String AMOUNT_DIFF = "AMOUNT_DIFF";
    public static final String COUNT_DIFF = "COUNT_DIFF";
    public static final String ONLY_OURS = "ONLY_OURS";
    public static final String ONLY_EXTERNAL = "ONLY_EXTERNAL";

    public static ReconItem summary(String cardCompanyCode, CardTotal ours, CardTotal bill, String mismatchReason) {
        return of(SUMMARY, cardCompanyCode, null, null,
                ours == null ? null : ours.amount(), bill == null ? null : bill.amount(),
                ours == null ? null : ours.count(), bill == null ? null : bill.count(), mismatchReason);
    }

    public static ReconItem detail(CardBillLine ours, CardBillLine billed, String mismatchReason) {
        CardBillLine key = ours != null ? ours : billed;
        return of(DETAIL, key.cardCompanyCode(), key.approvalNo(), key.transactionType(),
                ours == null ? null : ours.amount(), billed == null ? null : billed.amount(), null, null, mismatchReason);
    }

    private static ReconItem of(String level, String cardCompanyCode, String approvalNo, String transactionType,
                                BigDecimal expectedAmount, BigDecimal actualAmount, Integer expectedCount,
                                Integer actualCount, String mismatchReason) {
        // 차이 = 외부 − 우리. 한쪽에만 있으면 없는 쪽을 0으로 봄
        BigDecimal difference = orZero(actualAmount).subtract(orZero(expectedAmount));
        return new ReconItem(level, cardCompanyCode, approvalNo, transactionType, expectedAmount, actualAmount,
                difference, expectedCount, actualCount, mismatchReason == null ? "Y" : "N", mismatchReason);
    }

    public boolean matched() {
        return mismatchReason == null;
    }

    private static BigDecimal orZero(BigDecimal amount) {
        return amount == null ? BigDecimal.ZERO : amount;
    }
}
