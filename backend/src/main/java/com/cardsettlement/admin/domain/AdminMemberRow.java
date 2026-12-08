package com.cardsettlement.admin.domain;

public record AdminMemberRow(
        long memberId,
        String loginId,
        String memberName,
        String departmentCode,
        String positionName,
        boolean manager,
        boolean locked,
        int loginFailCount) {
}
