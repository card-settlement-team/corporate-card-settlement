package com.cardsettlement.recon.domain;

import java.math.BigDecimal;

/**
 * 건별 대사 한 줄. 키는 (카드사, 승인번호, 승인·취소 구분)이고 금액은 취소도 양수.
 */
public record CardBillLine(String cardCompanyCode, String approvalNo, String transactionType, BigDecimal amount) {
}
