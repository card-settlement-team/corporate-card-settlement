package com.cardsettlement.admin.dto;

import java.util.List;

public record UpdateRolesResponse(
        long memberId,
        List<String> roles) {
}
