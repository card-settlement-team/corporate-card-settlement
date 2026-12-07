package com.cardsettlement.mock.bank.transfer.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * IF-BANK-001(이체 요청) 및 IF-BANK-002(상태 조회) 응답. amount는 상태 조회에만 포함.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record BankTransferResponse(
        String transferNo,
        String status,
        BigDecimal amount,
        String bankTransactionNo,
        String resultCode,
        String resultMessage,
        OffsetDateTime processedAt) {
}
