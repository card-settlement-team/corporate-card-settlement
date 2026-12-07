package com.cardsettlement.approval.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;

import com.cardsettlement.approval.domain.ApprovalBoxRow;
import com.cardsettlement.approval.domain.ExpenseClaim;
import com.cardsettlement.common.config.ClockConfig;

public record ApprovalBoxResponse(
        int page,
        int size,
        long totalCount,
        List<Item> items) {

    public static ApprovalBoxResponse of(int page, int size, long totalCount,
                                         List<ApprovalBoxRow> rows, long requesterMemberId) {
        return new ApprovalBoxResponse(page, size, totalCount,
                rows.stream().map(row -> Item.of(row, requesterMemberId)).toList());
    }

    public record Item(
            long claimId,
            String writerName,
            String writerDepartmentName,
            BigDecimal totalAmount,
            int itemCount,
            String claimStatus,
            String summary,
            OffsetDateTime submittedAt,
            OffsetDateTime decidedAt,
            boolean approvable) {

        public static Item of(ApprovalBoxRow row, long requesterMemberId) {
            boolean approvable = ExpenseClaim.SUBMITTED.equals(row.claimStatus())
                    && row.writerMemberId() != requesterMemberId;
            return new Item(
                    row.claimId(),
                    row.writerName(),
                    row.writerDepartmentName(),
                    row.totalAmount(),
                    row.itemCount(),
                    row.claimStatus(),
                    buildSummary(row.firstMerchantName(), row.itemCount(), row.firstPurpose()),
                    toOffset(row.submittedAt()),
                    toOffset(row.decidedAt()),
                    approvable);
        }

        static String buildSummary(String firstMerchantName, int itemCount, String firstPurpose) {
            StringBuilder sb = new StringBuilder();
            if (firstMerchantName != null && !firstMerchantName.isBlank()) {
                sb.append(firstMerchantName);
            }
            if (itemCount > 1) {
                if (!sb.isEmpty()) {
                    sb.append(" ");
                }
                sb.append("외 ").append(itemCount - 1).append("건");
            }
            if (firstPurpose != null && !firstPurpose.isBlank()) {
                if (!sb.isEmpty()) {
                    sb.append(" · ");
                }
                sb.append(firstPurpose);
            }
            return sb.toString();
        }

        private static OffsetDateTime toOffset(LocalDateTime value) {
            return value == null ? null : value.atZone(ClockConfig.ZONE).toOffsetDateTime();
        }
    }
}
