package com.cardsettlement.admin.domain;

import java.time.LocalDateTime;

public record MemberAuditHistoryRow(
        long auditHistoryId,
        String eventType,
        long targetMemberId,
        String targetLoginId,
        String targetName,
        String departmentCode,
        String beforeValue,
        String afterValue,
        String actorLoginId,
        LocalDateTime occurredAt) {
}
