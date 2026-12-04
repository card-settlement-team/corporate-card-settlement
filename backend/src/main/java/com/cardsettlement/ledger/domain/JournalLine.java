package com.cardsettlement.ledger.domain;

import java.math.BigDecimal;

/**
 * journal_line 한 행. debitCreditType은 D(차변)·C(대변).
 */
public record JournalLine(
        long journalEntryId,
        int lineNo,
        String accountCode,
        String debitCreditType,
        BigDecimal amount,
        String departmentCode,
        String cardCompanyCode,
        long cardTransactionId,
        String createdBy) {

    public static final String DEBIT = "D";
    public static final String CREDIT = "C";

    public boolean isDebit() {
        return DEBIT.equals(debitCreditType);
    }
}
