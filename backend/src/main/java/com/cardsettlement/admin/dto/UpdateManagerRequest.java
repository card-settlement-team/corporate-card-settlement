package com.cardsettlement.admin.dto;

import jakarta.validation.constraints.NotNull;

public record UpdateManagerRequest(
        @NotNull(message = "필수입니다.")
        Long memberId) {
}
