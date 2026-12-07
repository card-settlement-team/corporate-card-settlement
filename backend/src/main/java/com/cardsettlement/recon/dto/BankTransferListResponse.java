package com.cardsettlement.recon.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * 모의 은행 GET /transfers?date= 응답. 금액은 래퍼 타입이라 값이 빠지면 0이 아니라 null로 받음.
 */
public record BankTransferListResponse(String date, List<Item> items) {

    public record Item(String transferNo, BigDecimal amount, String status, String depositAccountNo,
                       String bankTransactionNo, String processedAt) {
    }
}
