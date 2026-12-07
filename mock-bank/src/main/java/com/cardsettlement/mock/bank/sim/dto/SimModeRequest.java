package com.cardsettlement.mock.bank.sim.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * IF-SIM-001 POST /sim/mode 요청 (v0.0.7 공통 형식).
 */
public record SimModeRequest(
        @NotBlank String mode,
        @Min(0) @Max(65000) Integer delayMillis,
        @Size(max = 10) String cardCompanyCode,
        @Digits(integer = 15, fraction = 0) BigDecimal diffAmount,
        @Size(max = 50) String transferNo) {

    public SimModeRequest(String mode, Integer delayMillis) {
        this(mode, delayMillis, null, null, null);
    }
}
