package com.cardsettlement.mock.erp.journal.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;

public record ErpJournalRecord(
        Long journalId,
        String entryNo,
        String entryType,
        LocalDate entryDate,
        String accountingMonth,
        String originalEntryNo,
        String payload,
        String requestHash,
        Integer requestCount,
        OffsetDateTime receivedAt) {
}
