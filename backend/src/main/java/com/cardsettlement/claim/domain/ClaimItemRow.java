package com.cardsettlement.claim.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record ClaimItemRow(
        long claimItemId,
        long cardTransactionId,
        LocalDateTime transactedAt,
        String merchantName,
        BigDecimal totalAmount,
        String accountCode,
        String accountName,
        String purpose,
        boolean canceled) {
}
