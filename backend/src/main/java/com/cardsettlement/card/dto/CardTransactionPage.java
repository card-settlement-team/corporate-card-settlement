package com.cardsettlement.card.dto;

import java.util.List;

public record CardTransactionPage(int page, int size, long totalCount, List<CardTransactionItem> items) {
}
