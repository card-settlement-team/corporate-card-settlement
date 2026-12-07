package com.cardsettlement.mock.bank.transfer.domain;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public record BankTransferRecord(
        Long transferId,
        String transferNo,
        String idempotencyKey,
        String requestHash,
        String withdrawBankCode,
        String withdrawAccountNo,
        String depositBankCode,
        String depositAccountNo,
        String depositHolderName,
        BigDecimal amount,
        String memo,
        String status,
        String bankTransactionNo,
        String resultCode,
        String resultMessage,
        OffsetDateTime processedAt) {
}
