package com.cardsettlement.ledger.domain;

import java.time.LocalDate;

/**
 * journal_entry 한 행. 귀속월은 YYYYMM.
 * 원 전표 ID와 취소 카드 거래 ID는 반대 분개(REVERSAL)만 가짐.
 */
public record JournalEntry(
        long journalEntryId,
        String entryNo,
        String entryType,
        LocalDate entryDate,
        String accountingMonth,
        long sourceClaimId,
        Long originalEntryId,
        Long reversalCardTransactionId,
        String description,
        String createdBy) {

    public static final String NORMAL = "NORMAL";
    public static final String REVERSAL = "REVERSAL";

    public static JournalEntry normal(long journalEntryId, String entryNo, LocalDate entryDate, String accountingMonth,
                                      long sourceClaimId, String description, String createdBy) {
        return new JournalEntry(journalEntryId, entryNo, NORMAL, entryDate, accountingMonth, sourceClaimId,
                null, null, description, createdBy);
    }

    public static JournalEntry reversal(long journalEntryId, String entryNo, LocalDate entryDate, String accountingMonth,
                                        long sourceClaimId, long originalEntryId, long reversalCardTransactionId,
                                        String description, String createdBy) {
        return new JournalEntry(journalEntryId, entryNo, REVERSAL, entryDate, accountingMonth, sourceClaimId,
                originalEntryId, reversalCardTransactionId, description, createdBy);
    }
}
