package com.cardsettlement.mock.card.bill.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * IF-CARD-003: GET /bills/details 응답. 취소 거래의 billedAmount도 양수로 반환.
 */
public record CardBillDetailResponse(
        String month,
        String cardCompanyCode,
        Integer totalCount,
        List<Item> items) {

    public record Item(
            String approvalNo,
            String transactionType,
            OffsetDateTime transactedAt,
            BigDecimal billedAmount) {
    }
}
