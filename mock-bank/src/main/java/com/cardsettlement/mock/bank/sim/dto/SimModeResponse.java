package com.cardsettlement.mock.bank.sim.dto;

import java.time.OffsetDateTime;

public record SimModeResponse(
        String mode,
        int delayMs,
        OffsetDateTime updatedAt) {
}
