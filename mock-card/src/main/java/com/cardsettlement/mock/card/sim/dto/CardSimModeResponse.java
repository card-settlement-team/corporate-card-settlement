package com.cardsettlement.mock.card.sim.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record CardSimModeResponse(
        String mode,
        BigDecimal diffAmount,
        String targetCardCompanyCode,
        String targetApprovalNo,
        OffsetDateTime updatedAt) {
}
