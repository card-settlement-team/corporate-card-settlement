package com.cardsettlement.claim.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

import com.cardsettlement.approval.controller.ApprovalBoxController;
import com.cardsettlement.approval.dto.ApprovalBoxResponse;
import com.cardsettlement.approval.service.ApprovalBoxService;
import com.cardsettlement.auth.domain.MemberAuthRow;
import com.cardsettlement.auth.mapper.AuthMapper;
import com.cardsettlement.auth.security.JwtAuthenticationFilter;
import com.cardsettlement.auth.security.JwtProperties;
import com.cardsettlement.auth.security.JwtTokenProvider;
import com.cardsettlement.auth.security.SecurityConfig;
import com.cardsettlement.auth.security.SecurityErrorHandler;
import com.cardsettlement.card.controller.CardTransactionController;
import com.cardsettlement.card.service.CardTransactionQueryService;
import com.cardsettlement.claim.service.ClaimService;
import com.cardsettlement.common.config.ClockConfig;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.error.GlobalExceptionHandler;
import com.cardsettlement.common.trace.TraceIdFilter;
import com.cardsettlement.department.controller.DepartmentController;
import com.cardsettlement.department.dto.DepartmentListResponse;
import com.cardsettlement.department.service.DepartmentService;

@WebMvcTest(controllers = {
        DepartmentController.class,
        CardTransactionController.class,
        ClaimController.class,
        ApprovalBoxController.class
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
class ClaimCardWebMvcTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JwtTokenProvider jwtTokenProvider;

    @MockitoBean
    AuthMapper authMapper;

    @MockitoBean
    DepartmentService departmentService;

    @MockitoBean
    CardTransactionQueryService cardTransactionQueryService;

    @MockitoBean
    ClaimService claimService;

    @MockitoBean
    ApprovalBoxService approvalBoxService;

    private String employeeToken;
    private String approverToken;

    @BeforeEach
    void setUp() {
        when(authMapper.findByMemberId(12L)).thenReturn(Optional.of(
                new MemberAuthRow(12L, "kim.employee", "hash", "김직원", "D110", "영업1팀", "사원", "Y", false)));
        when(authMapper.findRolesByMemberId(12L)).thenReturn(List.of("EMPLOYEE"));

        when(authMapper.findByMemberId(3L)).thenReturn(Optional.of(
                new MemberAuthRow(3L, "kim.manager", "hash", "김팀장", "D110", "영업1팀", "팀장", "Y", true)));
        when(authMapper.findRolesByMemberId(3L)).thenReturn(List.of("EMPLOYEE"));

        employeeToken = "Bearer " + jwtTokenProvider.createToken(12L);
        approverToken = "Bearer " + jwtTokenProvider.createToken(3L);
    }

    @Test
    @DisplayName("COM-002: EMPLOYEE 토큰으로 부서 목록을 조회할 수 있다")
    void departmentsAccessibleForEmployee() throws Exception {
        when(departmentService.listActiveDepartments()).thenReturn(
                new DepartmentListResponse(List.of(
                        new DepartmentListResponse.DepartmentItem("D110", "영업1팀", "D100"))));

        mockMvc.perform(get("/api/departments").header("Authorization", employeeToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].departmentCode").value("D110"));
    }

    @Test
    @DisplayName("APV-001: APPROVER가 없는 EMPLOYEE는 결재함 접근 시 403 FORBIDDEN")
    void approvalsForbiddenForEmployeeWithoutApproverRole() throws Exception {
        mockMvc.perform(get("/api/approvals")
                        .header("Authorization", employeeToken)
                        .param("box", "PENDING"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("APV-001: APPROVER는 결재함을 조회할 수 있다")
    void approvalsAccessibleForApprover() throws Exception {
        when(approvalBoxService.list(3L, "PENDING", 1, 20))
                .thenReturn(new ApprovalBoxResponse(1, 20, 0, List.of()));

        mockMvc.perform(get("/api/approvals")
                        .header("Authorization", approverToken)
                        .param("box", "PENDING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(0));
    }

    @Test
    @DisplayName("CLM-003 (DEC-37): 상신에서 작성자용 CLAIM_HAS_CANCELED_TRANSACTION 문구가 그대로 응답된다")
    void submitReturnsWriterMessageForCanceledTransaction() throws Exception {
        String key = "22222222-2222-4222-8222-222222222222";
        when(claimService.submit(15L, 12L, "kim.employee", key))
                .thenThrow(new BusinessException(ErrorCode.CLAIM_HAS_CANCELED_TRANSACTION,
                        "취소된 카드 내역이 담겨 있습니다. 취소된 내역을 빼고 다시 상신해 주세요."));

        mockMvc.perform(post("/api/claims/15/submit")
                        .header("Authorization", employeeToken)
                        .header("Idempotency-Key", key))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CLAIM_HAS_CANCELED_TRANSACTION"))
                .andExpect(jsonPath("$.message").value("취소된 카드 내역이 담겨 있습니다. 취소된 내역을 빼고 다시 상신해 주세요."));
    }

    @Test
    @DisplayName("CLM-001: Idempotency-Key 누락 시 400 INVALID_REQUEST")
    void createRequiresIdempotencyKey() throws Exception {
        mockMvc.perform(post("/api/claims")
                        .header("Authorization", employeeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"cardTransactionId\":301}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("Idempotency-Key"));
    }

    @Test
    @DisplayName("CLM-001: 미인증 요청은 401 UNAUTHORIZED")
    void unauthenticatedClaimRequestReturns401() throws Exception {
        mockMvc.perform(get("/api/claims/my"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("CLM-001: items가 비어 있으면 Bean Validation으로 400 INVALID_REQUEST")
    void createValidatesEmptyItems() throws Exception {
        mockMvc.perform(post("/api/claims")
                        .header("Authorization", employeeToken)
                        .header("Idempotency-Key", "33333333-3333-4333-8333-333333333333")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("items"));
    }
}
