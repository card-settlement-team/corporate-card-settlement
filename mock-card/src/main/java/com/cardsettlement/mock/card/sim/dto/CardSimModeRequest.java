package com.cardsettlement.mock.card.sim.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CardSimModeRequest(
        @NotBlank String mode,
        @Digits(integer = 15, fraction = 0) BigDecimal diffAmount,
        @Size(max = 10) String targetCardCompanyCode,
        @Size(max = 20) String targetApprovalNo) {
}
