package com.cardsettlement.ledger.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record JournalEntryListResponse(int page, int size, long totalCount, List<Item> items) {

    public record Item(
            long journalEntryId,
            String entryNo,
            String entryType,
            LocalDate entryDate,
            String accountingMonth,
            long claimId,
            BigDecimal debitTotal,
            BigDecimal creditTotal,
            boolean balanced,
            Long originalEntryId,
            List<Long> reversalEntryIds) {
    }
}
