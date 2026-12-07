package com.cardsettlement.mock.bank.transfer.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * IF-BANK-001 이체 요청 본문.
 */
public record BankTransferRequest(
        @NotBlank @Size(max = 50) String transferNo,
        @NotBlank @Size(max = 10) String withdrawBankCode,
        @NotBlank @Size(max = 30) String withdrawAccountNo,
        @NotBlank @Size(max = 10) String depositBankCode,
        @NotBlank @Size(max = 30) String depositAccountNo,
        @NotBlank @Size(max = 50) String depositHolderName,
        @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 0) BigDecimal amount,
        @Size(max = 200) String memo) {
}
