package com.cardsettlement.admin.dto;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;

import com.cardsettlement.admin.domain.MemberAuditHistoryRow;
import com.cardsettlement.common.config.ClockConfig;

public record MemberAuditHistoryResponse(
        int page,
        int size,
        long totalCount,
        List<Item> items) {

    public static MemberAuditHistoryResponse of(int page, int size, long totalCount, List<MemberAuditHistoryRow> rows) {
        return new MemberAuditHistoryResponse(page, size, totalCount, rows.stream().map(Item::of).toList());
    }

    public record Item(
            long auditHistoryId,
            String eventType,
            long targetMemberId,
            String targetLoginId,
            String targetName,
            String departmentCode,
            String beforeValue,
            String afterValue,
            String actorLoginId,
            OffsetDateTime occurredAt) {

        public static Item of(MemberAuditHistoryRow row) {
            return new Item(
                    row.auditHistoryId(),
                    row.eventType(),
                    row.targetMemberId(),
                    row.targetLoginId(),
                    row.targetName(),
                    row.departmentCode(),
                    row.beforeValue(),
                    row.afterValue(),
                    row.actorLoginId(),
                    toOffset(row.occurredAt()));
        }

        private static OffsetDateTime toOffset(LocalDateTime value) {
            return value == null ? null : value.atZone(ClockConfig.ZONE).toOffsetDateTime();
        }
    }
}
