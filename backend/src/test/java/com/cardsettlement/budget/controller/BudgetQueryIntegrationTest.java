package com.cardsettlement.budget.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.cardsettlement.auth.security.JwtTokenProvider;
import com.cardsettlement.support.OracleTestSupport;

/**
 * API-BUD-001 (GET /api/budgets)가 V7 초기 데이터 및 V10 used_amount 컬럼을 포함해 정상 조회되는지 검증.
 */
@AutoConfigureMockMvc
class BudgetQueryIntegrationTest extends OracleTestSupport {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate appJdbc;

    @Autowired
    JwtTokenProvider jwtTokenProvider;

    @Test
    @DisplayName("BUD-001 (DEC-46): FINANCE 사용자가 부서 월 예산 조회 시 usedAmount를 포함해 반환한다")
    void listBudgetsIncludesUsedAmount() throws Exception {
        Long financeId = appJdbc.queryForObject(
                "SELECT member_id FROM member WHERE login_id = 'finance.lee'", Long.class);
        String financeBearer = "Bearer " + jwtTokenProvider.createToken(financeId);

        mockMvc.perform(get("/api/budgets")
                        .header("Authorization", financeBearer)
                        .param("month", "2026-12"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(5))
                .andExpect(jsonPath("$.items[0].departmentCode").value("D100"))
                .andExpect(jsonPath("$.items[0].departmentName").value("경영지원본부"))
                .andExpect(jsonPath("$.items[0].budgetAmount").isNumber())
                .andExpect(jsonPath("$.items[0].usedAmount").isNumber())
                .andExpect(jsonPath("$.items[0].balanceAmount").isNumber());
    }
}
