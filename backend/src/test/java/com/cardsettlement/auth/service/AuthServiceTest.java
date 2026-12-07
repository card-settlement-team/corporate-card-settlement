package com.cardsettlement.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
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

    private final AuthMapper authMapper = mock(AuthMapper.class);
    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private final JwtTokenProvider jwtTokenProvider = createJwtProvider();
    private final AuthService authService = new AuthService(authMapper, passwordEncoder, jwtTokenProvider);

    private static JwtTokenProvider createJwtProvider() {
        JwtProperties props = new JwtProperties();
        props.setSecret("test-only-jwt-secret-key-at-least-32-bytes-long");
        props.setExpirationSeconds(7200);
        return new JwtTokenProvider(props, new TestClock(Instant.parse("2026-12-08T01:00:00Z"), ClockConfig.ZONE));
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
        assertThat(response.user().departmentCode()).isEqualTo("D110");
        assertThat(response.user().departmentName()).isEqualTo("영업1팀");
        assertThat(response.user().position()).isEqualTo("팀장");
        assertThat(response.user().roles()).containsExactlyInAnyOrder("EMPLOYEE", "APPROVER");
    }

    @Test
    @DisplayName("비밀번호가 틀리면 LOGIN_FAILED 예외를 던진다")
    void loginFailsOnWrongPassword() {
        String hash = passwordEncoder.encode("password1234");
        MemberAuthRow user = new MemberAuthRow(5L, "kim.employee", hash, "김직원", "D110", "영업1팀", "사원", "Y", false);
        when(authMapper.findByLoginId("kim.employee")).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> authService.login("kim.employee", "wrong"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.LOGIN_FAILED);
    }

    @Test
    @DisplayName("비활성(use_yn=N) 사용자는 비밀번호가 맞아도 LOGIN_FAILED로 거부한다")
    void loginFailsForInactiveUser() {
        String hash = passwordEncoder.encode("password1234");
        MemberAuthRow retired = new MemberAuthRow(10L, "retired.user", hash, "퇴사자", "D110", "영업1팀", "사원", "N", false);
        when(authMapper.findByLoginId("retired.user")).thenReturn(Optional.of(retired));

        assertThatThrownBy(() -> authService.login("retired.user", "password1234"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.LOGIN_FAILED);
    }
}
