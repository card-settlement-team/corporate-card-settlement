package com.cardsettlement.mock.erp.sim.domain;

import java.time.OffsetDateTime;

public record ErpSimModeRecord(
        String mode,
        OffsetDateTime updatedAt) {

    public ErpSimMode simMode() {
        return ErpSimMode.valueOf(mode);
    }
}
