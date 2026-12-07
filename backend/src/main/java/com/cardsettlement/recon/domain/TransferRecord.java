package com.cardsettlement.recon.domain;

import java.math.BigDecimal;

/**
 * 이체 대사 한쪽의 이체 한 건. 우리 쪽은 payment_transfer, 은행 쪽은 일자별 이체 내역(카드사는 null).
 */
public record TransferRecord(String transferNo, String cardCompanyCode, BigDecimal amount, String status) {
}
