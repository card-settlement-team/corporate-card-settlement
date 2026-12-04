package com.cardsettlement.approval.dto;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;

import com.cardsettlement.approval.domain.ExpenseClaim;
import com.cardsettlement.common.config.ClockConfig;
import com.cardsettlement.ledger.domain.JournalEntry;

/**
 * 승인·반려 응답. 반려면 전표 ID·전표번호는 null.
 */
public record ClaimDecisionResult(
        long claimId,
        String claimStatus,
        Long journalEntryId,
        String entryNo,
        OffsetDateTime decidedAt) {

    public static ClaimDecisionResult approved(long claimId, JournalEntry entry, LocalDateTime decidedAt) {
        return new ClaimDecisionResult(claimId, ExpenseClaim.APPROVED, entry.journalEntryId(), entry.entryNo(),
                decidedAt.atZone(ClockConfig.ZONE).toOffsetDateTime());
    }

    public static ClaimDecisionResult rejected(long claimId, LocalDateTime decidedAt) {
        return new ClaimDecisionResult(claimId, ExpenseClaim.REJECTED, null, null,
                decidedAt.atZone(ClockConfig.ZONE).toOffsetDateTime());
    }
}
