package com.cardsettlement.mock.bank.transfer.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * IF-BANK-003: GET /transfers?date={YYYY-MM-DD}&withdrawAccountNo={계좌} 응답 (v0.0.7).
 */
public record BankTransferPageResponse(
        String date,
        List<Item> items) {

    public record Item(
            String transferNo,
            BigDecimal amount,
            String status,
            String depositAccountNo,
            String bankTransactionNo,
            OffsetDateTime processedAt) {
    }
}
