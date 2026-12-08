package com.cardsettlement.ledger.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record JournalEntryDetailResponse(
        long journalEntryId,
        String entryNo,
        String entryType,
        LocalDate entryDate,
        String accountingMonth,
        long claimId,
        Long originalEntryId,
        Long reversalCardTransactionId,
        List<Long> reversalEntryIds,
        BigDecimal debitTotal,
        BigDecimal creditTotal,
        boolean balanced,
        List<Line> lines) {

    public record Line(
            int lineNo,
            String accountCode,
            String accountName,
            String debitCredit,
            BigDecimal amount,
            String departmentCode,
            String cardCompanyCode,
            String cardCompanyName,
            Long cardTransactionId) {
    }
}
