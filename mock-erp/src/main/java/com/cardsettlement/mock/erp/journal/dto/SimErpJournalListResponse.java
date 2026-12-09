package com.cardsettlement.mock.erp.journal.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * IF-SIM-005 GET /sim/journals 응답 본문 (v0.0.14).
 */
public record SimErpJournalListResponse(List<Item> items) {

    public record Item(
            String entryNo,
            String entryType,
            OffsetDateTime receivedAt,
            Integer requestCount) {
    }
}
