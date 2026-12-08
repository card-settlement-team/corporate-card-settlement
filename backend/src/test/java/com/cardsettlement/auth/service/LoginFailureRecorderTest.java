package com.cardsettlement.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.cardsettlement.auth.domain.MemberLockState;
import com.cardsettlement.auth.mapper.AuthMapper;
import com.cardsettlement.common.config.ClockConfig;

@ExtendWith(MockitoExtension.class)
class LoginFailureRecorderTest {

    private static final LocalDateTime FIXED_KST_NOW = LocalDateTime.of(2026, 12, 8, 10, 0);

    @Mock
    AuthMapper authMapper;

    private LoginFailureRecorder recorder;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-08T01:00:00Z"), ClockConfig.ZONE);
        recorder = new LoginFailureRecorder(authMapper, clock);
    }

    @Test
    @DisplayName("4회째 실패는 login_fail_count만 4로 올리고 잠그지 않는다")
    void fourthFailureIncrementsWithoutLock() {
        when(authMapper.selectLockStateForUpdate(5L)).thenReturn(new MemberLockState(5L, 3, null));

        boolean locked = recorder.recordFailure(5L);

        assertThat(locked).isFalse();
        verify(authMapper).updateLoginFailure(5L, 4, null, FIXED_KST_NOW, "SYSTEM");
        verify(authMapper, never()).insertAccountLockAudit(anyLong(), any());
    }

    @Test
    @DisplayName("5회째 실패는 locked_at을 기록하고 ACCOUNT_LOCK 감사 이력을 남긴다")
    void fifthFailureLocksAndInsertsAudit() {
        when(authMapper.selectLockStateForUpdate(5L)).thenReturn(new MemberLockState(5L, 4, null));

        boolean locked = recorder.recordFailure(5L);

        assertThat(locked).isTrue();
        verify(authMapper).updateLoginFailure(5L, 5, FIXED_KST_NOW, FIXED_KST_NOW, "SYSTEM");
        verify(authMapper).insertAccountLockAudit(5L, FIXED_KST_NOW);
    }

    @Test
    @DisplayName("동시 실패로 이미 잠겨 있으면 횟수를 늘리지 않고 true만 반환한다")
    void alreadyLockedDoesNotIncrement() {
        when(authMapper.selectLockStateForUpdate(5L))
                .thenReturn(new MemberLockState(5L, 5, LocalDateTime.of(2026, 12, 8, 9, 59)));

        boolean locked = recorder.recordFailure(5L);

        assertThat(locked).isTrue();
        verify(authMapper, never()).updateLoginFailure(anyLong(), anyInt(), any(), any(), any());
        verify(authMapper, never()).insertAccountLockAudit(anyLong(), any());
    }
}
