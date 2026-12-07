package com.cardsettlement.closing.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.cardsettlement.auth.security.JwtTokenProvider;
import com.cardsettlement.support.OracleTestSupport;

/**
 * 마감 API를 실제 서비스·Oracle까지 태워 HTTP 응답을 봄.
 */
@AutoConfigureMockMvc
class ClosingControllerTest extends OracleTestSupport {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    JwtTokenProvider jwtTokenProvider;

    @Test
    @DisplayName("마감월 형식이 틀리면 400 INVALID_REQUEST, fieldErrors.field는 month이고 실행 행은 생기지 않는다")
    void rejectsMalformedMonth() throws Exception {
        Long financeMemberId = jdbcTemplate.queryForObject(
                "SELECT member_id FROM member WHERE login_id = 'finance.lee'", Long.class);
        String token = jwtTokenProvider.createToken(financeMemberId);
        int runsBefore = countRuns();

        for (String month : List.of("2026-13", "202612", "2026-1", "abc")) {
            mockMvc.perform(post("/api/closings/{month}/runs", month)
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("month"));
        }
        mockMvc.perform(get("/api/closings/{month}", "2026-13")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("month"));

        assertThat(countRuns()).isEqualTo(runsBefore);
    }

    private int countRuns() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM closing_run", Integer.class);
    }
}
