package com.cardsettlement.admin.domain;

public record AdminTargetMember(
        long memberId,
        String departmentCode,
        String useYn,
        boolean manager) {
}
