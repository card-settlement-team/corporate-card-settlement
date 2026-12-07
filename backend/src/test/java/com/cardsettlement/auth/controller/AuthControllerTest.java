package com.cardsettlement.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.cardsettlement.support.OracleTestSupport;

/**
 * Flyway V5 초기 데이터와 POST /api/auth/login 통합 검증 (Docker Oracle 필요).
 */
@AutoConfigureMockMvc
class AuthControllerTest extends OracleTestSupport {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("V5 초기 데이터(부서 5, 사용자 20, 법인카드 10장)가 공유 기준 데이터와 일치하게 적재된다")
    void v5InitialDataLoaded() {
        Integer deptCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM department WHERE created_by = 'SYSTEM'", Integer.class);
        Integer memberCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM member WHERE created_by = 'SYSTEM'", Integer.class);
        List<String> cardRefs = jdbcTemplate.queryForList(
                "SELECT card_ref_no || ':' || card_no_last4 FROM corporate_card WHERE created_by = 'SYSTEM' ORDER BY card_ref_no",
                String.class);

        assertThat(deptCount).isEqualTo(5);
        assertThat(memberCount).isEqualTo(20);
        assertThat(cardRefs).containsExactly(
                "C01-0000000001:1001",
                "C01-0000000002:1002",
                "C01-0000000003:1003",
                "C01-0000000004:1004",
                "C01-0000000005:1005",
                "C01-0000000006:1006",
                "C01-0000000007:1007",
                "C02-0000000001:2001",
                "C02-0000000002:2002",
                "C02-0000000003:2003"
        );
    }

    @Test
    @DisplayName("직원 kim.employee 로그인 시 JWT와 EMPLOYEE 권한이 반환된다")
    void employeeLoginSuccess() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"loginId\":\"kim.employee\",\"password\":\"password1234\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.expiresIn").value(7200))
                .andExpect(jsonPath("$.user.name").value("김직원"))
                .andExpect(jsonPath("$.user.departmentCode").value("D110"))
                .andExpect(jsonPath("$.user.departmentName").value("영업1팀"))
                .andExpect(jsonPath("$.user.position").value("사원"))
                .andExpect(jsonPath("$.user.roles[0]").value("EMPLOYEE"));
    }

    @Test
    @DisplayName("부서장 kim.manager 로그인 시 DB에 없는 APPROVER 권한이 계산되어 포함된다")
    void managerLoginIncludesApproverRole() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"loginId\":\"kim.manager\",\"password\":\"password1234\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.roles", org.hamcrest.Matchers.containsInAnyOrder("EMPLOYEE", "APPROVER")));
    }

    @Test
    @DisplayName("비밀번호가 틀리거나 비활성 계정이면 401 LOGIN_FAILED와 traceId를 반환한다")
    void loginFailedReturns401() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"loginId\":\"kim.employee\",\"password\":\"wrongpass\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("LOGIN_FAILED"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"loginId\":\"retired.user\",\"password\":\"password1234\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("LOGIN_FAILED"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    @DisplayName("필수 값이 비어있으면 400 INVALID_REQUEST와 fieldErrors를 반환한다")
    void blankFieldsReturn400() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"loginId\":\"\",\"password\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fieldErrors").isArray());
    }
}
