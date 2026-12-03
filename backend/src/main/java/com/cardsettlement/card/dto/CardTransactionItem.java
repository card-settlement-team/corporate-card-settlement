package com.cardsettlement.card.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * 모의 카드사 승인·취소 내역 한 건 (인터페이스 IF-CARD-001 items[]).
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
