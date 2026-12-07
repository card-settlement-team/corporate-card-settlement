package com.cardsettlement.auth.service;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.auth.domain.MemberAuthRow;
import com.cardsettlement.auth.dto.LoginResponse;
import com.cardsettlement.auth.mapper.AuthMapper;
import com.cardsettlement.auth.security.JwtTokenProvider;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.trace.TraceIdFilter;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final AuthMapper authMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;

    public AuthService(AuthMapper authMapper, PasswordEncoder passwordEncoder, JwtTokenProvider jwtTokenProvider) {
        this.authMapper = authMapper;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenProvider = jwtTokenProvider;
    }

    @Transactional(readOnly = true)
    public LoginResponse login(String loginId, String password) {
        MemberAuthRow member = authMapper.findByLoginId(loginId).orElse(null);
        if (member == null || !member.isActive() || !passwordEncoder.matches(password, member.passwordHash())) {
            // 비밀번호는 절대 로그에 남기지 않음 (API-AUTH-001 처리 규칙)
            log.warn("로그인 실패 loginId={} traceId={}", loginId, TraceIdFilter.currentTraceId());
            throw new BusinessException(ErrorCode.LOGIN_FAILED);
        }

        List<String> roles = new ArrayList<>(authMapper.findRolesByMemberId(member.memberId()));
        if (member.departmentManager() && !roles.contains("APPROVER")) {
            roles.add("APPROVER");
        }

        String accessToken = jwtTokenProvider.createToken(member.memberId());
        LoginResponse.UserInfo userInfo = new LoginResponse.UserInfo(
                member.memberId(),
                member.memberName(),
                member.departmentCode(),
                member.departmentName(),
                member.positionName(),
                List.copyOf(roles)
        );
        return new LoginResponse(accessToken, jwtTokenProvider.getExpirationSeconds(), userInfo);
    }
}
