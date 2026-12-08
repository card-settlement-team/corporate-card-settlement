package com.cardsettlement.admin.dto;

import java.util.List;

import jakarta.validation.constraints.NotEmpty;

public record UpdateRolesRequest(
        @NotEmpty(message = "필수입니다.")
        List<String> roles) {
}
