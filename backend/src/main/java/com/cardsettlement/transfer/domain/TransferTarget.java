package com.cardsettlement.transfer.domain;

import java.math.BigDecimal;

/**
 * 확정 실행에서 받은 카드사 청구 내역과 그 카드사 결제 계좌. 이미 만든 이체가 있으면 이체번호·상태가 채워짐.
 */
public record TransferTarget(
        String cardCompanyCode,
        String cardCompanyName,
        long cardBillId,
        long closingRunId,
        BigDecimal amount,
        String depositBankCode,
        String depositAccountNo,
        String depositHolderName,
        String transferNo,
        String transferStatus) {
}
