package com.cardsettlement.mock.erp.sim.dto;

import java.time.OffsetDateTime;

/**
 * IF-SIM-001 GET/POST /sim/mode 응답 (v0.0.14).
 */
public record ErpSimModeResponse(
        String server,
        String mode,
        Integer delayMillis,
        OffsetDateTime changedAt) {
}
