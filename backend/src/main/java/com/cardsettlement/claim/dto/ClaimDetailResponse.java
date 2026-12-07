package com.cardsettlement.claim.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;

import com.cardsettlement.claim.domain.ClaimAllocationRow;
import com.cardsettlement.claim.domain.ClaimHeaderRow;
import com.cardsettlement.claim.domain.ClaimHistoryRow;
import com.cardsettlement.claim.domain.ClaimItemRow;
import com.cardsettlement.common.config.ClockConfig;

public record ClaimDetailResponse(
        long claimId,
        String claimStatus,
        MemberRef writer,
        MemberRef approver,
        BigDecimal totalAmount,
        List<Item> items,
        List<Allocation> allocations,
        Long journalEntryId,
        String entryNo,
        boolean deletable,
        String lastRejectReason,
        List<History> history,
        OffsetDateTime updatedAt) {

    public static ClaimDetailResponse of(ClaimHeaderRow header,
                                         List<ClaimItemRow> items,
                                         List<ClaimAllocationRow> allocations,
                                         List<ClaimHistoryRow> history,
                                         long requesterMemberId) {
        BigDecimal totalAmount = items.stream()
                .map(ClaimItemRow::totalAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        MemberRef approver = header.approverMemberId() == null
                ? null
                : new MemberRef(header.approverMemberId(), header.approverName());
        boolean deletable = header.writerMemberId() == requesterMemberId
                && ClaimHeaderRow.DRAFT.equals(header.claimStatus())
                && !header.hasSubmitHistory();
        return new ClaimDetailResponse(
                header.claimId(),
                header.claimStatus(),
                new MemberRef(header.writerMemberId(), header.writerName()),
                approver,
                totalAmount,
                items.stream().map(Item::of).toList(),
                allocations.stream().map(Allocation::of).toList(),
                header.journalEntryId(),
                header.entryNo(),
                deletable,
                header.lastRejectReason(),
                history.stream().map(History::of).toList(),
                toOffset(header.updatedAt()));
    }

    private static OffsetDateTime toOffset(LocalDateTime value) {
        return value == null ? null : value.atZone(ClockConfig.ZONE).toOffsetDateTime();
    }

    public record MemberRef(long id, String name) {
    }

    public record Item(
            long claimItemId,
            long cardTransactionId,
            OffsetDateTime transactedAt,
            String merchantName,
            BigDecimal totalAmount,
            String accountCode,
            String accountName,
            String purpose) {

        public static Item of(ClaimItemRow row) {
            return new Item(
                    row.claimItemId(),
                    row.cardTransactionId(),
                    toOffset(row.transactedAt()),
                    row.merchantName(),
                    row.totalAmount(),
                    row.accountCode(),
                    row.accountName(),
                    row.purpose());
        }
    }

    public record Allocation(
            String departmentCode,
            String departmentName,
            int rate) {

        public static Allocation of(ClaimAllocationRow row) {
            return new Allocation(row.departmentCode(), row.departmentName(), row.rate());
        }
    }

    public record History(
            String actionType,
            String actorName,
            String reason,
            OffsetDateTime actedAt) {

        public static History of(ClaimHistoryRow row) {
            return new History(row.actionType(), row.actorName(), row.reason(), toOffset(row.actedAt()));
        }
    }
}
