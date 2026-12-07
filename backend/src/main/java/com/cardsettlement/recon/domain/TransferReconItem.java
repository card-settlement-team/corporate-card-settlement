package com.cardsettlement.recon.domain;

import java.math.BigDecimal;

/**
 * 이체 대사 결과 한 줄(recon_result의 BANK_TRANSFER DETAIL). 한쪽에만 있으면 없는 쪽 금액·상태는 null.
 */
public record TransferReconItem(
        String transferNo,
        String cardCompanyCode,
        BigDecimal expectedAmount,
        BigDecimal actualAmount,
        BigDecimal differenceAmount,
        String expectedStatus,
        String actualStatus,
        String matchYn,
        String mismatchReason) {

    public static final String STATUS_DIFF = "STATUS_DIFF";

    public static TransferReconItem of(TransferRecord ours, TransferRecord bank, String mismatchReason) {
        TransferRecord key = ours != null ? ours : bank;
        BigDecimal expected = ours == null ? null : ours.amount();
        BigDecimal actual = bank == null ? null : bank.amount();
        // 차이 = 은행 − 우리. 한쪽에만 있으면 없는 쪽을 0으로 봄
        BigDecimal difference = orZero(actual).subtract(orZero(expected));
        return new TransferReconItem(key.transferNo(), key.cardCompanyCode(), expected, actual, difference,
                ours == null ? null : ours.status(), bank == null ? null : bank.status(),
                mismatchReason == null ? "Y" : "N", mismatchReason);
    }

    public boolean matched() {
        return mismatchReason == null;
    }

    private static BigDecimal orZero(BigDecimal amount) {
        return amount == null ? BigDecimal.ZERO : amount;
    }
}
