package com.cardsettlement.transfer.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * 은행 이체 요청 응답(IF-BANK-001)과 상태 조회 응답(IF-BANK-002). amount는 상태 조회에만 옴.
 */
public record BankTransferResponse(
        String transferNo,
        String status,
        BigDecimal amount,
        String bankTransactionNo,
        String resultCode,
        String resultMessage,
        OffsetDateTime processedAt) {
}
