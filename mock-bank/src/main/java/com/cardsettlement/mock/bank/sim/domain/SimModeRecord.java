package com.cardsettlement.mock.bank.sim.domain;

import java.time.OffsetDateTime;

public record SimModeRecord(
        String mode,
        int delayMs,
        OffsetDateTime updatedAt) {

    public SimMode simMode() {
        return SimMode.valueOf(mode);
    }
}
