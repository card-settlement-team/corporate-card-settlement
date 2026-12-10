package com.cardsettlement.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.ZoneOffset;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.cardsettlement.common.config.ClockConfig;

/**
 * 테스트 Oracle의 DB 시각이 업무 시각(Clock)과 같은 시간대인지 확인 (Docker Oracle 필요).
 */
class OracleTimeZoneTest extends OracleTestSupport {

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    Clock clock;

    @Test
    @DisplayName("앱 계정으로 읽은 SYSTIMESTAMP의 시간대가 Clock 시간대(Asia/Seoul, +09:00)와 같다")
    void databaseTimeZoneMatchesClockZone() {
        String dbOffset = jdbcTemplate.queryForObject("SELECT TO_CHAR(SYSTIMESTAMP, 'TZH:TZM') FROM dual", String.class);

        ZoneOffset clockOffset = ClockConfig.ZONE.getRules().getOffset(clock.instant());
        assertThat(dbOffset).isEqualTo(clockOffset.getId());
    }
}
