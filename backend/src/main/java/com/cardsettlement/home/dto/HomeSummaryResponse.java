package com.cardsettlement.home.dto;

import java.math.BigDecimal;

public record HomeSummaryResponse(
        BigDecimal monthlyUsageAmount,
        int unclaimedCount,
        Integer pendingApprovalCount,
        String closingMonth,
        String closingStatus,
        Integer processingTransferCount,
        Integer reconMismatchCount) {
}
