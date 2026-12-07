package com.cardsettlement.mock.card.bill.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * IF-CARD-002: GET /bills 응답.
 */
public record CardBillResponse(String month, List<Item> items) {

    public record Item(String cardCompanyCode, BigDecimal billTotalAmount, Integer billCount) {
    }
}
