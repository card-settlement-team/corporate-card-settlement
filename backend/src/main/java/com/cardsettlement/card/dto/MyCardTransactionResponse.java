package com.cardsettlement.card.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;

import com.cardsettlement.card.domain.MyCardTransactionRow;
import com.cardsettlement.common.config.ClockConfig;

public record MyCardTransactionResponse(
        int page,
        int size,
        long totalCount,
        List<Item> items) {

    public static MyCardTransactionResponse of(int page, int size, long totalCount, List<MyCardTransactionRow> rows) {
        return new MyCardTransactionResponse(page, size, totalCount, rows.stream().map(Item::of).toList());
    }

    public record Item(
            long cardTransactionId,
            String cardNoLast4,
            String transactionType,
            String approvalNo,
            OffsetDateTime transactedAt,
            String merchantName,
            BigDecimal totalAmount,
            BigDecimal supplyAmount,
            BigDecimal vatAmount,
            boolean canceled,
            String departmentCode,
            String departmentName,
            Long claimId,
            String claimStatus) {

        public static Item of(MyCardTransactionRow row) {
            return new Item(
                    row.cardTransactionId(),
                    row.cardNoLast4(),
                    row.transactionType(),
                    row.approvalNo(),
                    toOffset(row.transactedAt()),
                    row.merchantName(),
                    row.totalAmount(),
                    row.supplyAmount(),
                    row.vatAmount(),
                    row.canceled(),
                    row.departmentCode(),
                    row.departmentName(),
                    row.claimId(),
                    row.claimStatus());
        }

        private static OffsetDateTime toOffset(LocalDateTime value) {
            return value == null ? null : value.atZone(ClockConfig.ZONE).toOffsetDateTime();
        }
    }
}
