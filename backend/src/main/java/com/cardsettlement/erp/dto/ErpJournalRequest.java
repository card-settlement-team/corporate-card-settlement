package com.cardsettlement.erp.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * IF-ERP-001 요청 본문. 아웃박스 payload로 저장됨.
 */
public record ErpJournalRequest(
        String entryNo,
        String entryType,
        LocalDate entryDate,
        String accountingMonth,
        String originalEntryNo,
        List<Line> lines) {

    public record Line(
            int lineNo,
            String accountCode,
            String debitCredit,
            BigDecimal amount,
            String departmentCode) {
    }
}
