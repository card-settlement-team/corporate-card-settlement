package com.cardsettlement.claim.domain;

import java.time.LocalDateTime;

public record CardTxValidationRow(
        long cardTransactionId,
        String transactionType,
        long holderMemberId,
        String departmentCode,
        LocalDateTime transactedAt,
        Long claimedByClaimId) {
}
