package com.cardsettlement.auth.domain;

import java.time.LocalDateTime;

public record MemberLockState(
        long memberId,
        int loginFailCount,
        LocalDateTime lockedAt) {
}
