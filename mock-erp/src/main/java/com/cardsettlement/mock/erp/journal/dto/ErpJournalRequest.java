package com.cardsettlement.mock.erp.journal.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * IF-ERP-001 POST /journals 요청 본문 (v0.0.14).
 */
public record ErpJournalRequest(
        @NotBlank @Size(max = 20) String entryNo,
        @NotBlank @Pattern(regexp = "NORMAL|REVERSAL", message = "NORMAL 또는 REVERSAL이어야 합니다.") String entryType,
        @NotNull LocalDate entryDate,
        @NotBlank @Pattern(regexp = "\\d{4}-\\d{2}", message = "YYYY-MM 형식이어야 합니다.") String accountingMonth,
        @Size(max = 20) String originalEntryNo,
        @NotEmpty List<@Valid LineRequest> lines) {

    public record LineRequest(
            @NotNull @Min(1) Integer lineNo,
            @NotBlank @Size(max = 20) String accountCode,
            @NotBlank @Pattern(regexp = "D|C", message = "D 또는 C이어야 합니다.") String debitCredit,
            @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 0) BigDecimal amount,
            @NotBlank @Size(max = 20) String departmentCode) {
    }
}
