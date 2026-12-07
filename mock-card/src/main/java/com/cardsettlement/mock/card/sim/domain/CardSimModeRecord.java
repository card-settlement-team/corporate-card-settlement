package com.cardsettlement.mock.card.sim.domain;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public record CardSimModeRecord(
        String mode,
        BigDecimal diffAmount,
        String targetCardCompanyCode,
        String targetApprovalNo,
        OffsetDateTime updatedAt) {

    public CardSimMode simMode() {
        return CardSimMode.valueOf(mode);
    }
}
