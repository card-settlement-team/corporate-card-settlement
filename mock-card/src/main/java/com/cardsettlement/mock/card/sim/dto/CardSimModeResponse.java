package com.cardsettlement.mock.card.sim.dto;

import java.time.OffsetDateTime;

/**
 * IF-SIM-001 GET/POST /sim/mode 응답 (v0.0.7).
 */
public record CardSimModeResponse(
        String server,
        String mode,
        Integer delayMillis,
        OffsetDateTime changedAt) {
}
