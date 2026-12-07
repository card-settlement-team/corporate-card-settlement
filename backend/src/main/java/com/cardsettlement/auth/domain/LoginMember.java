package com.cardsettlement.auth.domain;

import java.util.List;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * 인증 필터가 DB에서 읽어 SecurityContext에 넣는 로그인 사용자 정보.
 * Controller는 @AuthenticationPrincipal LoginMember로 받고, Service에는 memberId/loginId만 전달한다.
 */
public record LoginMember(
        Long memberId,
        String loginId,
        List<String> roles
) {
    public LoginMember {
        roles = roles == null ? List.of() : List.copyOf(roles);
    }

    public List<GrantedAuthority> toAuthorities() {
        return roles.stream()
                .<GrantedAuthority>map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                .toList();
    }
}
