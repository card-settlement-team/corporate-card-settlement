package com.cardsettlement.mock.bank.sim.domain;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public record SimModeRecord(
        String mode,
        int delayMs,
        BigDecimal diffAmount,
        String targetTransferNo,
        OffsetDateTime updatedAt) {

    public SimMode simMode() {
        return SimMode.valueOf(mode);
    }
}
