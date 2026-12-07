package com.cardsettlement.auth.dto;

import java.util.List;

/**
 * API-AUTH-001 로그인 응답 본문.
 */
public record LoginResponse(
        String accessToken,
        long expiresIn,
        UserInfo user
) {
    public record UserInfo(
            Long id,
            String name,
            String departmentCode,
            String departmentName,
            String position,
            List<String> roles
    ) {
    }
}
