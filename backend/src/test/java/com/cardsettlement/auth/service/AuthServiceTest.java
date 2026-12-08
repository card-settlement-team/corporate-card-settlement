package com.cardsettlement.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.cardsettlement.auth.domain.MemberAuthRow;
import com.cardsettlement.auth.dto.LoginResponse;
import com.cardsettlement.auth.mapper.AuthMapper;
import com.cardsettlement.auth.security.JwtProperties;
import com.cardsettlement.auth.security.JwtTokenProvider;
import com.cardsettlement.common.config.ClockConfig;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.support.TestClock;

class AuthServiceTest {

    private final TestClock clock = new TestClock(Instant.parse("2026-12-08T01:00:00Z"), ClockConfig.ZONE);
    private final AuthMapper authMapper = mock(AuthMapper.class);
    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private final JwtTokenProvider jwtTokenProvider = createJwtProvider(clock);
    private final LoginFailureRecorder loginFailureRecorder = mock(LoginFailureRecorder.class);
    private final AuthService authService = new AuthService(
            authMapper, passwordEncoder, jwtTokenProvider, loginFailureRecorder, clock);

    private static JwtTokenProvider createJwtProvider(TestClock clock) {
        JwtProperties props = new JwtProperties();
        props.setSecret("test-only-jwt-secret-key-at-least-32-bytes-long");
        props.setExpirationSeconds(7200);
        return new JwtTokenProvider(props, clock);
    }

    @Test
    @DisplayName("정상 로그인 시 JWT와 사용자 정보(부서장인 경우 APPROVER 포함)를 반환한다")
    void loginSuccessWithApproverCalculation() {
        String hash = passwordEncoder.encode("password1234");
        MemberAuthRow manager = new MemberAuthRow(4L, "kim.manager", hash, "김팀장", "D110", "영업1팀", "팀장", "Y", true);
        when(authMapper.findByLoginId("kim.manager")).thenReturn(Optional.of(manager));
        when(authMapper.findRolesByMemberId(4L)).thenReturn(List.of("EMPLOYEE"));

        LoginResponse response = authService.login("kim.manager", "password1234");

        assertThat(response.expiresIn()).isEqualTo(7200L);
        assertThat(jwtTokenProvider.parseMemberId(response.accessToken())).contains(4L);
        assertThat(response.user().id()).isEqualTo(4L);
        assertThat(response.user().name()).isEqualTo("김팀장");
        assertThat(response.user().roles()).containsExactlyInAnyOrder("EMPLOYEE", "APPROVER");
        verify(authMapper, never()).resetLoginFailCount(anyLong(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("DEC-47: 실패 횟수가 남아있던 사용자가 정상 로그인하면 실패 횟수를 0으로 초기화한다")
    void loginSuccessResetsNonZeroFailCount() {
        String hash = passwordEncoder.encode("password1234");
        MemberAuthRow user = new MemberAuthRow(5L, "kim.employee", hash, "김직원", "D110", "영업1팀", "사원", "Y", false, 3, null);
        when(authMapper.findByLoginId("kim.employee")).thenReturn(Optional.of(user));
        when(authMapper.findRolesByMemberId(5L)).thenReturn(List.of("EMPLOYEE"));

        authService.login("kim.employee", "password1234");

        verify(authMapper).resetLoginFailCount(5L, LocalDateTime.of(2026, 12, 8, 10, 0), "kim.employee");
    }

    @Test
    @DisplayName("비밀번호가 틀리면 실패를 기록하고 5회 미만이면 LOGIN_FAILED 예외를 던진다")
    void loginFailsOnWrongPassword() {
        String hash = passwordEncoder.encode("password1234");
        MemberAuthRow user = new MemberAuthRow(5L, "kim.employee", hash, "김직원", "D110", "영업1팀", "사원", "Y", false);
        when(authMapper.findByLoginId("kim.employee")).thenReturn(Optional.of(user));
        when(loginFailureRecorder.recordFailure(5L)).thenReturn(false);

        assertThatThrownBy(() -> authService.login("kim.employee", "wrong"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.LOGIN_FAILED);
        verify(loginFailureRecorder).recordFailure(5L);
    }

    @Test
    @DisplayName("DEC-47: 5회째 실패로 잠기면 401 ACCOUNT_LOCKED를 던진다")
    void fifthFailureThrowsAccountLocked() {
        String hash = passwordEncoder.encode("password1234");
        MemberAuthRow user = new MemberAuthRow(5L, "kim.employee", hash, "김직원", "D110", "영업1팀", "사원", "Y", false, 4, null);
        when(authMapper.findByLoginId("kim.employee")).thenReturn(Optional.of(user));
        when(loginFailureRecorder.recordFailure(5L)).thenReturn(true);

        assertThatThrownBy(() -> authService.login("kim.employee", "wrong"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ACCOUNT_LOCKED);
    }

    @Test
    @DisplayName("DEC-47: 이미 잠긴 계정은 비밀번호가 맞아도 검사하지 않고 401 ACCOUNT_LOCKED")
    void lockedAccountRejectedBeforePasswordCheck() {
        String hash = passwordEncoder.encode("password1234");
        MemberAuthRow locked = new MemberAuthRow(5L, "kim.employee", hash, "김직원", "D110", "영업1팀", "사원", "Y", false,
                5, LocalDateTime.of(2026, 12, 8, 9, 30));
        when(authMapper.findByLoginId("kim.employee")).thenReturn(Optional.of(locked));

        assertThatThrownBy(() -> authService.login("kim.employee", "password1234"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ACCOUNT_LOCKED);
        verify(loginFailureRecorder, never()).recordFailure(anyLong());
    }

    @Test
    @DisplayName("비활성(use_yn=N) 사용자는 횟수를 세지 않고 LOGIN_FAILED로 거부한다")
    void loginFailsForInactiveUser() {
        String hash = passwordEncoder.encode("password1234");
        MemberAuthRow retired = new MemberAuthRow(10L, "retired.user", hash, "퇴사자", "D110", "영업1팀", "사원", "N", false);
        when(authMapper.findByLoginId("retired.user")).thenReturn(Optional.of(retired));

        assertThatThrownBy(() -> authService.login("retired.user", "password1234"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.LOGIN_FAILED);
        verify(loginFailureRecorder, never()).recordFailure(anyLong());
    }
}
