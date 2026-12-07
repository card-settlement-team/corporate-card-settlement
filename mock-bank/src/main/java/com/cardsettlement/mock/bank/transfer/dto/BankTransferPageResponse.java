package com.cardsettlement.mock.bank.transfer.dto;

import java.util.List;

/**
 * IF-BANK-003: GET /transfers?date={YYYY-MM-DD} 일자별 이체 내역 조회 응답.
 */
public record BankTransferPageResponse(
        String date,
        int page,
        int size,
        long totalCount,
        List<BankTransferResponse> items) {
}
