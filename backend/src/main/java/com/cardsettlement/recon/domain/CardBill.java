package com.cardsettlement.recon.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * card_bill 한 행. 마감 실행마다 받은 청구 내역을 덮어쓰지 않고 쌓음.
 */
public record CardBill(
        long closingRunId,
        String cardCompanyCode,
        String billingMonth,
        BigDecimal billTotalAmount,
        int billCount,
        LocalDateTime receivedAt,
        String createdBy) {
}
