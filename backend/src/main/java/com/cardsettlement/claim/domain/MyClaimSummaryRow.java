package com.cardsettlement.claim.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record MyClaimSummaryRow(
        long claimId,
        String claimStatus,
        BigDecimal totalAmount,
        int itemCount,
        String approverName,
        Long journalEntryId,
        String entryNo,
        boolean hasSubmitHistory,
        String lastRejectReason,
        LocalDateTime updatedAt) {
}
