package com.cardsettlement.mock.card.transaction.dto;

import java.util.List;

/**
 * IF-SIM-003 GET /sim/cards 응답 (v0.0.7).
 */
public record SimCardListResponse(List<Item> items) {

    public record Item(
            String cardRefNo,
            String cardCompanyCode,
            String cardNoLast4,
            String holderName) {
    }
}
