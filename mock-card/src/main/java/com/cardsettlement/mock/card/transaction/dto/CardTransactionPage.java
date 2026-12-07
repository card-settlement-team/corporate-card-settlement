package com.cardsettlement.mock.card.transaction.dto;

import java.util.List;

/**
 * IF-CARD-001 GET /transactions 응답.
 */
public record CardTransactionPage(
        int page,
        int size,
        long totalCount,
        List<CardTransactionItem> items) {
}
