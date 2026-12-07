package com.cardsettlement.mock.card.transaction.domain;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public record RecentApprovalRow(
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
