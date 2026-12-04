package com.cardsettlement.ledger.domain;

import java.time.LocalDate;

/**
 * journal_entry 한 행(정상 전표). 귀속월은 YYYYMM.
 */
public record JournalEntry(
        long journalEntryId,
        String entryNo,
        LocalDate entryDate,
        String accountingMonth,
        long sourceClaimId,
        String description,
        String createdBy) {
}
