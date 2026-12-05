package com.cardsettlement.recon.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * 모의 카드사 GET /bills 응답(IF-CARD-002). 숫자는 래퍼 타입이라 값이 빠지면 0이 아니라 null로 받음.
 */
public record CardBillResponse(String month, List<Item> items) {

    public record Item(String cardCompanyCode, BigDecimal billTotalAmount, Integer billCount) {
    }
}
