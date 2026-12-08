package com.cardsettlement.auth.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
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
    private final LoginFailureRecorder loginFailureRecorder;
    private final Clock clock;

    public AuthService(AuthMapper authMapper,
                       PasswordEncoder passwordEncoder,
                       JwtTokenProvider jwtTokenProvider,
                       LoginFailureRecorder loginFailureRecorder,
                       Clock clock) {
        this.authMapper = authMapper;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenProvider = jwtTokenProvider;
        this.loginFailureRecorder = loginFailureRecorder;
        this.clock = clock;
    }

    @Transactional
    public LoginResponse login(String loginId, String password) {
        MemberAuthRow member = authMapper.findByLoginId(loginId).orElse(null);
        // 1. 사용자 없음 / 비활성 -> 횟수 세지 않고 401 LOGIN_FAILED
        if (member == null || !member.isActive()) {
            log.warn("로그인 실패 loginId={} traceId={}", loginId, TraceIdFilter.currentTraceId());
            throw new BusinessException(ErrorCode.LOGIN_FAILED);
        }
        // 2. 잠긴 계정 -> 비밀번호 검사하지 않고 401 ACCOUNT_LOCKED
        if (member.isLocked()) {
            log.warn("로그인 실패(계정 잠금) loginId={} traceId={}", loginId, TraceIdFilter.currentTraceId());
            throw new BusinessException(ErrorCode.ACCOUNT_LOCKED);
        }
        // 3. 비밀번호 불일치 -> REQUIRES_NEW 트랜잭션으로 실패 기록 커밋 후 예외
        if (!passwordEncoder.matches(password, member.passwordHash())) {
            log.warn("로그인 실패 loginId={} traceId={}", loginId, TraceIdFilter.currentTraceId());
            boolean locked = loginFailureRecorder.recordFailure(member.memberId());
            throw new BusinessException(locked ? ErrorCode.ACCOUNT_LOCKED : ErrorCode.LOGIN_FAILED);
        }

        // 4. 성공 시 실패 횟수가 0이 아닐 때만 0으로 초기화
        if (member.loginFailCount() > 0) {
            LocalDateTime now = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
            authMapper.resetLoginFailCount(member.memberId(), now, member.loginId());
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
