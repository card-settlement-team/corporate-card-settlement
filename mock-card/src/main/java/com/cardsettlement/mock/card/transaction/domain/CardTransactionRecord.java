package com.cardsettlement.mock.card.transaction.domain;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public record CardTransactionRecord(
        Long transactionId,
        String cardCompanyCode,
        String approvalNo,
        String transactionType,
        String cardRefNo,
        String cardNoLast4,
        OffsetDateTime transactedAt,
        BigDecimal totalAmount,
        BigDecimal supplyAmount,
        BigDecimal vatAmount,
        String merchantName,
        String merchantBusinessNo,
        OffsetDateTime registeredAt) {
}
