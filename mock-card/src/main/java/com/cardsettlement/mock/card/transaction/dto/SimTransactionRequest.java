package com.cardsettlement.mock.card.transaction.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * IF-SIM-002 POST /sim/transactions 요청 (APPROVAL / CANCEL).
 */
public record SimTransactionRequest(
        @NotBlank String transactionType,
        @NotBlank @Size(max = 10) String cardCompanyCode,
        @NotBlank @Size(max = 20) String cardRefNo,
        @Size(max = 20) String approvalNo,
        @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 0) BigDecimal totalAmount,
        @DecimalMin(value = "0", inclusive = true) @Digits(integer = 15, fraction = 0) BigDecimal supplyAmount,
        @DecimalMin(value = "0", inclusive = true) @Digits(integer = 15, fraction = 0) BigDecimal vatAmount,
        @Size(max = 100) String merchantName,
        @Pattern(regexp = "\\d{10}") String merchantBusinessNo,
        OffsetDateTime transactedAt) {
}
