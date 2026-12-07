package com.cardsettlement.mock.card.transaction.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * IF-SIM-004 GET /sim/transactions 응답 (취소되지 않은 최근 승인 거래).
 */
public record SimRecentTransactionResponse(List<Item> items) {

    public record Item(
            String cardCompanyCode,
            String cardCompanyName,
            String approvalNo,
            String cardRefNo,
            String cardNoLast4,
            String holderName,
            OffsetDateTime transactedAt,
            BigDecimal totalAmount,
            BigDecimal supplyAmount,
            BigDecimal vatAmount,
            String merchantName,
            OffsetDateTime registeredAt) {
    }
}
