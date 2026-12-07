package com.cardsettlement.auth.domain;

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
        boolean departmentManager
) {
    public boolean isActive() {
        return "Y".equals(useYn);
    }
}
