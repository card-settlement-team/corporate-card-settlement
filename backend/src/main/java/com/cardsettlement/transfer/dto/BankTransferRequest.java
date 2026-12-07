package com.cardsettlement.transfer.dto;

import java.math.BigDecimal;

/**
 * 은행 이체 요청 본문(IF-BANK-001). 금액·계좌는 이체 행에 저장한 값 그대로라 재전송해도 본문이 같음.
 */
public record BankTransferRequest(
        String transferNo,
        String withdrawBankCode,
        String withdrawAccountNo,
        String depositBankCode,
        String depositAccountNo,
        String depositHolderName,
        BigDecimal amount,
        String memo) {
}
