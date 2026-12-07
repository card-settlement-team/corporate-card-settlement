package com.cardsettlement.mock.bank.sim.dto;

import java.time.OffsetDateTime;

/**
 * IF-SIM-001 GET/POST /sim/mode 응답 (v0.0.7).
 */
public record SimModeResponse(
        String server,
        String mode,
        Integer delayMillis,
        OffsetDateTime changedAt) {
}
