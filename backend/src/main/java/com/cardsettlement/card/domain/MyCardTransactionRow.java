package com.cardsettlement.card.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record MyCardTransactionRow(
        long cardTransactionId,
        String cardNoLast4,
        String transactionType,
        String approvalNo,
        LocalDateTime transactedAt,
        String merchantName,
        BigDecimal totalAmount,
        BigDecimal supplyAmount,
        BigDecimal vatAmount,
        boolean canceled,
        String departmentCode,
        String departmentName,
        Long claimId,
        String claimStatus) {
}
