package com.cardsettlement.account.dto;

import java.util.List;

public record AccountCodeListResponse(List<Item> items) {

    public record Item(
            String accountCode,
            String accountName,
            String accountType) {
    }
}
