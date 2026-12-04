package com.cardsettlement.approval.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 결의 항목과 그 카드 거래. 금액은 카드사가 보낸 값 그대로.
 * departmentCode는 카드 소속 부서, canceled는 같은 승인번호의 취소 내역이 들어왔는지.
 */
public record ClaimItem(
        long cardTransactionId,
        String cardCompanyCode,
        String accountCode,
        String departmentCode,
        LocalDateTime transactedAt,
        BigDecimal totalAmount,
        BigDecimal supplyAmount,
        BigDecimal vatAmount,
        boolean canceled) {
}
