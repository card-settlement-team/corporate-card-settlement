package com.cardsettlement.auth.security;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.cardsettlement.auth.domain.LoginMember;
import com.cardsettlement.auth.domain.MemberAuthRow;
import com.cardsettlement.auth.mapper.AuthMapper;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Bearer JWT의 sub(memberId)로 매 요청마다 DB에서 사용자·권한·부서장 여부를 조회해
 * LoginMember를 SecurityContext에 설정한다(DEC-27, DEC-36).
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtTokenProvider jwtTokenProvider;
    private final AuthMapper authMapper;

    public JwtAuthenticationFilter(JwtTokenProvider jwtTokenProvider, AuthMapper authMapper) {
        this.jwtTokenProvider = jwtTokenProvider;
        this.authMapper = authMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith(BEARER_PREFIX)) {
            String token = header.substring(BEARER_PREFIX.length()).trim();
            jwtTokenProvider.parseMemberId(token).ifPresent(memberId -> {
                MemberAuthRow member = authMapper.findByMemberId(memberId).orElse(null);
                if (member != null && member.isActive()) {
                    List<String> roles = resolveRoles(memberId, member.departmentManager());
                    LoginMember principal = new LoginMember(member.memberId(), member.loginId(), roles);
                    UsernamePasswordAuthenticationToken authentication =
                            new UsernamePasswordAuthenticationToken(principal, null, principal.toAuthorities());
                    SecurityContextHolder.getContext().setAuthentication(authentication);
                } else {
                    SecurityContextHolder.clearContext();
                }
            });
        }
        filterChain.doFilter(request, response);
    }

    private List<String> resolveRoles(Long memberId, boolean departmentManager) {
        List<String> roles = new ArrayList<>(authMapper.findRolesByMemberId(memberId));
        if (departmentManager && !roles.contains("APPROVER")) {
            roles.add("APPROVER");
        }
        return List.copyOf(roles);
    }
}
