package com.cardsettlement.claim.domain;

import java.time.LocalDateTime;

public record ClaimHeaderRow(
        long claimId,
        long writerMemberId,
        String writerName,
        Long approverMemberId,
        String approverName,
        String claimStatus,
        Long journalEntryId,
        String entryNo,
        boolean hasSubmitHistory,
        String lastRejectReason,
        LocalDateTime updatedAt) {

    public static final String DRAFT = "DRAFT";
    public static final String SUBMITTED = "SUBMITTED";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";
}
