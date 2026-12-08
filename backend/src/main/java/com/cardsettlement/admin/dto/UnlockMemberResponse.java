package com.cardsettlement.admin.dto;

public record UnlockMemberResponse(
        long memberId,
        boolean locked,
        int loginFailCount) {
}
