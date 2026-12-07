package com.cardsettlement.mock.bank.sim.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record SimModeResponse(
        String mode,
        int delayMs,
        BigDecimal diffAmount,
        String targetTransferNo,
        OffsetDateTime updatedAt) {
}
