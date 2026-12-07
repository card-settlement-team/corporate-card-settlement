package com.cardsettlement.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.cardsettlement.support.OracleTestSupport;
import com.jayway.jsonpath.JsonPath;

/**
 * Security 필터, 401/403 공통 오류 형식, 비활성 사용자 즉시 차단 검증 (Docker Oracle 필요).
 */
@AutoConfigureMockMvc
class SecurityAccessTest extends OracleTestSupport {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("토큰 없이 보호된 API 호출 시 401 UNAUTHORIZED와 traceId를 반환한다")
    void unauthenticatedReturns401ErrorResponse() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/closings/2026-11"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.message").value("로그인이 필요합니다."))
                .andExpect(jsonPath("$.fieldErrors").doesNotExist())
                .andExpect(header().string("X-Trace-Id", matchesPattern("[0-9a-f]{32}")))
                .andReturn();

        String traceId = JsonPath.read(result.getResponse().getContentAsString(), "$.traceId");
        assertThat(traceId).isEqualTo(result.getResponse().getHeader("X-Trace-Id"));
    }

    @Test
    @DisplayName("EMPLOYEE가 FINANCE 전용 API를 호출하면 403 FORBIDDEN 공통 오류 형식을 반환한다")
    void employeeCallingFinanceApiReturns403() throws Exception {
        String token = loginAndGetToken("kim.employee", "password1234");

        mockMvc.perform(get("/api/closings/2026-11")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.message").value("이 기능을 사용할 권한이 없습니다."))
                .andExpect(jsonPath("$.fieldErrors").doesNotExist())
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    @DisplayName("FINANCE가 /api/closings 호출 시 Security를 통과하고 입력 검증(400)까지 도달한다")
    void financePassesSecurityCheck() throws Exception {
        String token = loginAndGetToken("finance.lee", "password1234");

        mockMvc.perform(post("/api/closings/2026-13/runs")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    @DisplayName("유효한 토큰이라도 DB에서 use_yn='N'으로 바뀌면 다음 요청부터 401을 반환한다")
    void deactivatedUserIsRejectedImmediately() throws Exception {
        String token = loginAndGetToken("lee.employee", "password1234");
        try {
            jdbcTemplate.update("UPDATE member SET use_yn = 'N' WHERE login_id = 'lee.employee'");

            mockMvc.perform(get("/api/transfers?month=2026-11")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        } finally {
            jdbcTemplate.update("UPDATE member SET use_yn = 'Y' WHERE login_id = 'lee.employee'");
        }
    }

    private String loginAndGetToken(String loginId, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"loginId\":\"" + loginId + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
    }
}
