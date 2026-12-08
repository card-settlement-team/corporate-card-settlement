package com.cardsettlement.admin.dto;

import java.util.List;

public record AdminMemberListResponse(
        int page,
        int size,
        long totalCount,
        List<Item> items) {

    public record Item(
            long memberId,
            String loginId,
            String name,
            String departmentCode,
            String position,
            List<String> roles,
            boolean manager,
            boolean locked,
            int loginFailCount) {
    }
}
