package com.cardsettlement.mock.card.transaction.dto;

/**
 * IF-SIM-002 POST /sim/transactions 응답 (v0.0.7: HTTP 200, {"item": ...}).
 */
public record SimTransactionResponse(CardTransactionItem item) {
}
