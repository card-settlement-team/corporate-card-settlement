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

    // 금액은 양수 그대로 두고 차대만 바꿈(journal_line CHECK amount > 0). 카드 거래 ID는 취소 내역으로
    public JournalLine reversed(long reversalEntryId, int lineNo, long cancelTransactionId, String createdBy) {
        return new JournalLine(reversalEntryId, lineNo, accountCode, isDebit() ? CREDIT : DEBIT, amount,
                departmentCode, cardCompanyCode, cancelTransactionId, createdBy);
    }
}
