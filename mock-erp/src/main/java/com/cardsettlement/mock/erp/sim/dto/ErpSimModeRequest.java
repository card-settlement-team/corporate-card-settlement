package com.cardsettlement.mock.erp.sim.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * IF-SIM-001 POST /sim/mode 요청 (v0.0.14 공통 형식).
 */
public record ErpSimModeRequest(
        @NotBlank String mode,
        Integer delayMillis,
        @Size(max = 10) String cardCompanyCode,
        BigDecimal diffAmount,
        @Size(max = 50) String transferNo) {

    public ErpSimModeRequest(String mode) {
        this(mode, null, null, null, null);
    }
}
