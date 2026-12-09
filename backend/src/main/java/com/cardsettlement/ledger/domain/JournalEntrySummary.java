package com.cardsettlement.ledger.domain;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 전표 머리와 분개 줄 차변·대변 합계. 귀속월은 YYYYMM.
 */
public record JournalEntrySummary(
        long journalEntryId,
        String entryNo,
        String entryType,
        LocalDate entryDate,
        String accountingMonth,
        long claimId,
        Long originalEntryId,
        Long reversalCardTransactionId,
        BigDecimal debitTotal,
        BigDecimal creditTotal) {

    public boolean isBalanced() {
        return debitTotal.compareTo(creditTotal) == 0;
    }
}
