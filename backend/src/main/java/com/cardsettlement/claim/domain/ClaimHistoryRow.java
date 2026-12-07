package com.cardsettlement.claim.domain;

import java.time.LocalDateTime;

public record ClaimHistoryRow(
        String actionType,
        String actorName,
        String reason,
        LocalDateTime actedAt) {
}
