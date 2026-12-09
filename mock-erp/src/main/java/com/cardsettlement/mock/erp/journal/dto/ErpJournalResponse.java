package com.cardsettlement.mock.erp.journal.dto;

import java.time.OffsetDateTime;

/**
 * IF-ERP-001 POST /journals 응답 본문 (v0.0.14).
 */
public record ErpJournalResponse(
        String entryNo,
        OffsetDateTime receivedAt) {
}
