package com.cardsettlement.mock.card.sim.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * IF-SIM-001 POST /sim/mode 요청 (v0.0.7 공통 형식).
 */
public record CardSimModeRequest(
        @NotBlank String mode,
        Integer delayMillis,
        @Size(max = 10) String cardCompanyCode,
        @Digits(integer = 15, fraction = 0) BigDecimal diffAmount,
        @Size(max = 50) String transferNo) {

    public CardSimModeRequest(String mode, BigDecimal diffAmount, String cardCompanyCode) {
        this(mode, null, cardCompanyCode, diffAmount, null);
    }
}
