package com.cardsettlement.claim.dto;

import com.cardsettlement.claim.domain.ApproverRow;

public record ApproverPreviewResponse(Approver approver) {

    public static ApproverPreviewResponse of(ApproverRow row) {
        return new ApproverPreviewResponse(row == null
                ? null
                : new Approver(row.memberId(), row.memberName(), row.positionName()));
    }

    public record Approver(long id, String name, String position) {
    }
}
