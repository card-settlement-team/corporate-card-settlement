package com.cardsettlement.recon.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * recon_result 조회 한 행. 카드사명은 card_company에서 붙임.
 */
public record ReconResultRow(
        String reconType,
        String baseKey,
        int runNo,
        String level,
        String cardCompanyCode,
        String cardCompanyName,
        String approvalNo,
        String transactionType,
        String transferNo,
        BigDecimal expectedAmount,
        BigDecimal actualAmount,
        BigDecimal differenceAmount,
        Integer expectedCount,
        Integer actualCount,
        String expectedStatus,
        String actualStatus,
        boolean matched,
        String mismatchReason,
        LocalDateTime reconciledAt) {
}
