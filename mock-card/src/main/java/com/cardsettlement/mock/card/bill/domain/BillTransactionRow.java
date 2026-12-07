package com.cardsettlement.mock.card.bill.domain;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public record BillTransactionRow(
        String cardCompanyCode,
        String approvalNo,
        String transactionType,
        OffsetDateTime transactedAt,
        BigDecimal totalAmount) {
}
