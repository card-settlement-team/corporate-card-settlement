package com.cardsettlement.admin.domain;

import java.time.LocalDateTime;

public record AdminTargetMember(
        long memberId,
        String departmentCode,
        String useYn,
        int loginFailCount,
        LocalDateTime lockedAt) {

    public boolean isLocked() {
        return lockedAt != null;
    }
}
