package com.cardsettlement.recon.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 모의 카드사 GET /bills/details 응답(IF-CARD-003). 청구 금액은 취소도 양수.
 */
public record CardBillDetailResponse(String month, String cardCompanyCode, Integer totalCount, List<Item> items) {

    public record Item(String approvalNo, String transactionType, OffsetDateTime transactedAt, BigDecimal billedAmount) {
    }
}
