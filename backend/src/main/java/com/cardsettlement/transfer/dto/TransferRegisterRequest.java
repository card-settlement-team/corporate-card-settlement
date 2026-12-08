package com.cardsettlement.transfer.dto;

import jakarta.validation.constraints.NotBlank;

public record TransferRegisterRequest(@NotBlank String billingMonth) {
}
