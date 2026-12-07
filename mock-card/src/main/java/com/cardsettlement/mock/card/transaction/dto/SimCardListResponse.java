package com.cardsettlement.mock.card.transaction.dto;

import java.util.List;

/**
 * IF-SIM-003 GET /sim/cards 응답.
 */
public record SimCardListResponse(List<Item> items) {

    public record Item(
            String cardCompanyCode,
            String cardCompanyName,
            String cardRefNo,
            String cardNoLast4,
            String holderName,
            String useYn) {
    }
}
