package com.cardsettlement.mock.bank.sim.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record SimModeRequest(
        @NotBlank String mode,
        @Min(0) @Max(30000) Integer delayMs) {
}
