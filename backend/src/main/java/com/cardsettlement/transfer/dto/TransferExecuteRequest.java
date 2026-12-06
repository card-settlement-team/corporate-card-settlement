package com.cardsettlement.transfer.dto;

import jakarta.validation.constraints.NotBlank;

public record TransferExecuteRequest(@NotBlank String billingMonth) {
}
