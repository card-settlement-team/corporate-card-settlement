package com.cardsettlement.mock.card.transaction.dto;

import java.util.List;

/**
 * IF-SIM-004 GET /sim/transactions 응답 (v0.0.7: IF-CARD-001 items[]와 동일 형식).
 */
public record SimRecentTransactionResponse(List<CardTransactionItem> items) {
}
