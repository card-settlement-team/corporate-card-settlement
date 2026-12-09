package com.cardsettlement.admin.controller;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.cardsettlement.account.controller.AccountCodeController;
import com.cardsettlement.account.dto.AccountCodeListResponse;
import com.cardsettlement.account.service.AccountCodeService;
import com.cardsettlement.admin.dto.AdminMemberListResponse;
import com.cardsettlement.admin.dto.MemberAuditHistoryResponse;
import com.cardsettlement.admin.dto.UnlockMemberResponse;
import com.cardsettlement.admin.dto.UpdateManagerResponse;
import com.cardsettlement.admin.service.AdminService;
import com.cardsettlement.auth.domain.MemberAuthRow;
import com.cardsettlement.auth.mapper.AuthMapper;
import com.cardsettlement.auth.security.JwtAuthenticationFilter;
import com.cardsettlement.auth.security.JwtProperties;
import com.cardsettlement.auth.security.JwtTokenProvider;
import com.cardsettlement.auth.security.SecurityConfig;
import com.cardsettlement.auth.security.SecurityErrorHandler;
import com.cardsettlement.budget.controller.BudgetController;
import com.cardsettlement.budget.dto.BudgetListResponse;
import com.cardsettlement.budget.service.BudgetService;
import com.cardsettlement.common.config.ClockConfig;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.error.GlobalExceptionHandler;
import com.cardsettlement.common.trace.TraceIdFilter;
import com.cardsettlement.home.controller.HomeController;
import com.cardsettlement.home.dto.HomeSummaryResponse;
import com.cardsettlement.home.service.HomeSummaryService;

@WebMvcTest(controllers = {
        HomeController.class,
        AdminController.class,
        BudgetController.class,
        AccountCodeController.class
})
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtTokenProvider.class,
        JwtProperties.class,
        SecurityErrorHandler.class,
        GlobalExceptionHandler.class,
        TraceIdFilter.class,
        ClockConfig.class
})
@TestPropertySource(properties = {
        "jwt.secret=test-only-jwt-secret-key-at-least-32-bytes-long",
        "jwt.expiration-seconds=7200"
})
class HomeAdminWebMvcTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JwtTokenProvider jwtTokenProvider;

    @MockitoBean
    AuthMapper authMapper;

    @MockitoBean
    HomeSummaryService homeSummaryService;

    @MockitoBean
    AdminService adminService;

    @MockitoBean
    BudgetService budgetService;

    @MockitoBean
    AccountCodeService accountCodeService;

    private String employeeToken;
    private String financeToken;
    private String adminToken;

    @BeforeEach
    void setUp() {
        when(authMapper.findByMemberId(12L)).thenReturn(Optional.of(
                new MemberAuthRow(12L, "kim.employee", "hash", "김직원", "D110", "영업1팀", "사원", "Y", false)));
        when(authMapper.findRolesByMemberId(12L)).thenReturn(List.of("EMPLOYEE"));

        when(authMapper.findByMemberId(2L)).thenReturn(Optional.of(
                new MemberAuthRow(2L, "finance.lee", "hash", "이재무", "D140", "재무팀", "팀장", "Y", true)));
        when(authMapper.findRolesByMemberId(2L)).thenReturn(List.of("EMPLOYEE", "FINANCE"));

        when(authMapper.findByMemberId(1L)).thenReturn(Optional.of(
                new MemberAuthRow(1L, "admin", "hash", "시스템관리자", "D100", "경영지원본부", "본부장", "Y", true)));
        when(authMapper.findRolesByMemberId(1L)).thenReturn(List.of("EMPLOYEE", "ADMIN"));

        employeeToken = "Bearer " + jwtTokenProvider.createToken(12L);
        financeToken = "Bearer " + jwtTokenProvider.createToken(2L);
        adminToken = "Bearer " + jwtTokenProvider.createToken(1L);
    }

    @Test
    @DisplayName("HOME-001: EMPLOYEE는 홈 요약을 조회할 수 있다")
    void homeSummaryAccessibleForEmployee() throws Exception {
        when(homeSummaryService.summary(12L, false, false)).thenReturn(
                new HomeSummaryResponse(BigDecimal.valueOf(182000), 3, null, null, null, null, null));

        mockMvc.perform(get("/api/home/summary").header("Authorization", employeeToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.monthlyUsageAmount").value(182000))
                .andExpect(jsonPath("$.unclaimedCount").value(3));
    }

    @Test
    @DisplayName("ADM-001: ADMIN이 아닌 사용자는 관리자 API 접근 시 403 FORBIDDEN")
    void adminMembersForbiddenForNonAdmin() throws Exception {
        mockMvc.perform(get("/api/admin/members").header("Authorization", financeToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("ADM-001: ADMIN은 사용자 목록을 조회할 수 있다")
    void adminMembersAccessibleForAdmin() throws Exception {
        when(adminService.listMembers(null, 1, 20)).thenReturn(new AdminMemberListResponse(1, 20, 0, List.of()));

        mockMvc.perform(get("/api/admin/members").header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(0));
    }

    @Test
    @DisplayName("ADM-002: 본인 권한 변경 시 403 SELF_ROLE_CHANGE_NOT_ALLOWED 응답")
    void selfRoleChangeReturns403() throws Exception {
        when(adminService.updateMemberRoles(1L, List.of("EMPLOYEE", "ADMIN"), 1L, "admin"))
                .thenThrow(new BusinessException(ErrorCode.SELF_ROLE_CHANGE_NOT_ALLOWED));

        mockMvc.perform(put("/api/admin/members/1/roles")
                        .header("Authorization", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"EMPLOYEE\",\"ADMIN\"]}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SELF_ROLE_CHANGE_NOT_ALLOWED"));
    }

    @Test
    @DisplayName("ADM-003: ADMIN은 부서장을 지정할 수 있다")
    void updateManagerAccessibleForAdmin() throws Exception {
        when(adminService.updateDepartmentManager("D110", 3L, "admin"))
                .thenReturn(new UpdateManagerResponse("D110", 3L));

        mockMvc.perform(put("/api/admin/departments/D110/manager")
                        .header("Authorization", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memberId\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.departmentCode").value("D110"))
                .andExpect(jsonPath("$.managerMemberId").value(3));
    }

    @Test
    @DisplayName("BUD-001: FINANCE가 아니면 403, FINANCE는 200")
    void budgetsSecurityCheck() throws Exception {
        mockMvc.perform(get("/api/budgets").header("Authorization", employeeToken).param("month", "2026-12"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        when(budgetService.listByMonth("2026-12")).thenReturn(new BudgetListResponse(List.of(
                new BudgetListResponse.Item("D110", "영업1팀",
                        BigDecimal.valueOf(5000000), BigDecimal.valueOf(900000), BigDecimal.valueOf(4100000)))));

        mockMvc.perform(get("/api/budgets").header("Authorization", financeToken).param("month", "2026-12"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].departmentCode").value("D110"))
                .andExpect(jsonPath("$.items[0].budgetAmount").value(5000000))
                .andExpect(jsonPath("$.items[0].usedAmount").value(900000))
                .andExpect(jsonPath("$.items[0].balanceAmount").value(4100000));
    }

    @Test
    @DisplayName("COM-001: EMPLOYEE는 계정과목 목록을 조회할 수 있고 미인증은 401")
    void accountCodesAccessibleForEmployee() throws Exception {
        mockMvc.perform(get("/api/account-codes"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        when(accountCodeService.listActiveAccountCodes(null)).thenReturn(new AccountCodeListResponse(
                List.of(new AccountCodeListResponse.Item("811", "복리후생비", "EXPENSE"))));

        mockMvc.perform(get("/api/account-codes").header("Authorization", employeeToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].accountCode").value("811"));
    }

    @Test
    @DisplayName("ADM-004: ADMIN만 계정 잠금 해제를 호출할 수 있다")
    void unlockMemberSecurityAndResponse() throws Exception {
        mockMvc.perform(put("/api/admin/members/12/unlock").header("Authorization", employeeToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        when(adminService.unlockMember(12L, "admin")).thenReturn(new UnlockMemberResponse(12L, false, 0));

        mockMvc.perform(put("/api/admin/members/12/unlock").header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.memberId").value(12))
                .andExpect(jsonPath("$.locked").value(false))
                .andExpect(jsonPath("$.loginFailCount").value(0));
    }

    @Test
    @DisplayName("ADM-005: ADMIN만 사용자 감사 이력을 조회할 수 있다")
    void memberAuditHistoriesSecurityAndResponse() throws Exception {
        mockMvc.perform(get("/api/admin/member-audit-histories").header("Authorization", financeToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        when(adminService.listAuditHistories(null, null, 1, 20))
                .thenReturn(new MemberAuditHistoryResponse(1, 20, 0, List.of()));

        mockMvc.perform(get("/api/admin/member-audit-histories").header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(0));
    }
}
