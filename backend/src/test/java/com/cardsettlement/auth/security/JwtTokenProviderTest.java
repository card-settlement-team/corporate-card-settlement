package com.cardsettlement.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.cardsettlement.common.config.ClockConfig;
import com.cardsettlement.support.TestClock;

class JwtTokenProviderTest {

    private static final String SECRET = "test-only-jwt-secret-key-at-least-32-bytes-long";

    @Test
    @DisplayName("토큰을 발급하고 유효 시간(7200초) 안에 sub(memberId)를 복원한다")
    void createAndParseToken() {
        TestClock clock = new TestClock(Instant.parse("2026-12-08T01:00:00Z"), ClockConfig.ZONE);
        JwtProperties props = new JwtProperties();
        props.setSecret(SECRET);
        props.setExpirationSeconds(7200);
        JwtTokenProvider provider = new JwtTokenProvider(props, clock);

        String token = provider.createToken(12L);

        assertThat(provider.parseMemberId(token)).contains(12L);
        clock.advance(Duration.ofSeconds(7199));
        assertThat(provider.parseMemberId(token)).contains(12L);
    }

    @Test
    @DisplayName("유효 시간(7200초)이 지난 토큰은 검증에 실패한다")
    void rejectsExpiredToken() {
        TestClock clock = new TestClock(Instant.parse("2026-12-08T01:00:00Z"), ClockConfig.ZONE);
        JwtProperties props = new JwtProperties();
        props.setSecret(SECRET);
        props.setExpirationSeconds(7200);
        JwtTokenProvider provider = new JwtTokenProvider(props, clock);

        String token = provider.createToken(12L);
        clock.advance(Duration.ofSeconds(7201));

        assertThat(provider.parseMemberId(token)).isEmpty();
    }

    @Test
    @DisplayName("변조되었거나 다른 키로 서명된 토큰은 거부된다")
    void rejectsTamperedToken() {
        TestClock clock = new TestClock(Instant.parse("2026-12-08T01:00:00Z"), ClockConfig.ZONE);
        JwtProperties props = new JwtProperties();
        props.setSecret(SECRET);
        JwtTokenProvider provider = new JwtTokenProvider(props, clock);

        String token = provider.createToken(12L);
        String tampered = token.substring(0, token.length() - 2) + "xx";

        assertThat(provider.parseMemberId(tampered)).isEmpty();
        assertThat(provider.parseMemberId("")).isEmpty();
        assertThat(provider.parseMemberId(null)).isEmpty();
    }

    @Test
    @DisplayName("32바이트 미만 JWT 비밀키는 기동 시 거부한다")
    void rejectsShortSecret() {
        TestClock clock = new TestClock(Instant.parse("2026-12-08T01:00:00Z"), ClockConfig.ZONE);
        JwtProperties props = new JwtProperties();
        props.setSecret("short-secret");

        assertThatThrownBy(() -> new JwtTokenProvider(props, clock))
                .isInstanceOf(IllegalStateException.class);
    }
}
