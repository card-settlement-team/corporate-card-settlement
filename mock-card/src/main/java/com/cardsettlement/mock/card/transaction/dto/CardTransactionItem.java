package com.cardsettlement.mock.card.transaction.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * IF-CARD-001 GET /transactions items[] 및 IF-SIM-002 응답.
 */
public record CardTransactionItem(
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
