package com.cardsettlement.approval.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record ApprovalBoxRow(
        long claimId,
        long writerMemberId,
        String writerName,
        String writerDepartmentName,
        BigDecimal totalAmount,
        int itemCount,
        String claimStatus,
        String firstMerchantName,
        String firstPurpose,
        LocalDateTime submittedAt,
        LocalDateTime decidedAt) {
}
