package com.cardsettlement.claim.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;

import com.cardsettlement.claim.domain.ClaimHeaderRow;
import com.cardsettlement.claim.domain.MyClaimSummaryRow;
import com.cardsettlement.common.config.ClockConfig;

public record MyClaimListResponse(
        int page,
        int size,
        long totalCount,
        List<Item> items) {

    public static MyClaimListResponse of(int page, int size, long totalCount, List<MyClaimSummaryRow> rows) {
        return new MyClaimListResponse(page, size, totalCount, rows.stream().map(Item::of).toList());
    }

    public record Item(
            long claimId,
            String claimStatus,
            BigDecimal totalAmount,
            int itemCount,
            String approverName,
            Long journalEntryId,
            String entryNo,
            boolean deletable,
            String lastRejectReason,
            OffsetDateTime updatedAt) {

        public static Item of(MyClaimSummaryRow row) {
            boolean deletable = ClaimHeaderRow.DRAFT.equals(row.claimStatus()) && !row.hasSubmitHistory();
            return new Item(
                    row.claimId(),
                    row.claimStatus(),
                    row.totalAmount(),
                    row.itemCount(),
                    row.approverName(),
                    row.journalEntryId(),
                    row.entryNo(),
                    deletable,
                    row.lastRejectReason(),
                    toOffset(row.updatedAt()));
        }

        private static OffsetDateTime toOffset(LocalDateTime value) {
            return value == null ? null : value.atZone(ClockConfig.ZONE).toOffsetDateTime();
        }
    }
}
