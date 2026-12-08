package com.cardsettlement.auth.domain;

import java.time.LocalDateTime;

/**
 * member + department 조인 조회 결과 (로그인 및 토큰 인증 시 사용).
 */
public record MemberAuthRow(
        Long memberId,
        String loginId,
        String passwordHash,
        String memberName,
        String departmentCode,
        String departmentName,
        String positionName,
        String useYn,
        boolean departmentManager,
        int loginFailCount,
        LocalDateTime lockedAt
) {
    public MemberAuthRow(Long memberId,
                         String loginId,
                         String passwordHash,
                         String memberName,
                         String departmentCode,
                         String departmentName,
                         String positionName,
                         String useYn,
                         boolean departmentManager) {
        this(memberId, loginId, passwordHash, memberName, departmentCode, departmentName,
                positionName, useYn, departmentManager, 0, null);
    }

    public boolean isActive() {
        return "Y".equals(useYn);
    }

    public boolean isLocked() {
        return lockedAt != null;
    }
}
