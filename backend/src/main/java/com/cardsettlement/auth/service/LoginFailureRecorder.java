package com.cardsettlement.auth.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.auth.domain.MemberLockState;
import com.cardsettlement.auth.mapper.AuthMapper;

/**
 * 로그인 실패 횟수 증가 및 5회째 잠금 기록을 별도 트랜잭션(REQUIRES_NEW)으로 커밋(DEC-47).
 */
@Component
public class LoginFailureRecorder {

    public static final int MAX_LOGIN_FAILURES = 5;
    private static final String SYSTEM_ACTOR = "SYSTEM";

    private final AuthMapper authMapper;
    private final Clock clock;

    public LoginFailureRecorder(AuthMapper authMapper, Clock clock) {
        this.authMapper = authMapper;
        this.clock = clock;
    }

    /**
     * member 행을 FOR UPDATE로 잠근 뒤 실패 횟수를 1 증가시킨다.
     * 이미 잠겨 있으면 횟수를 늘리지 않고 true 반환. 5회째면 잠금 시각과 ACCOUNT_LOCK 감사 이력을 저장하고 true 반환.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean recordFailure(long memberId) {
        MemberLockState state = authMapper.selectLockStateForUpdate(memberId);
        if (state == null) {
            return false;
        }
        if (state.lockedAt() != null) {
            return true;
        }

        int nextCount = state.loginFailCount() + 1;
        LocalDateTime now = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
        if (nextCount >= MAX_LOGIN_FAILURES) {
            authMapper.updateLoginFailure(memberId, nextCount, now, now, SYSTEM_ACTOR);
            authMapper.insertAccountLockAudit(memberId, now);
            return true;
        }

        authMapper.updateLoginFailure(memberId, nextCount, null, now, SYSTEM_ACTOR);
        return false;
    }
}
