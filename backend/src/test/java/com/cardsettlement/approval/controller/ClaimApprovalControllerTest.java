package com.cardsettlement.approval.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.web.servlet.MockMvc;

import com.cardsettlement.auth.security.JwtTokenProvider;
import com.cardsettlement.support.ApprovalFixture;
import com.cardsettlement.support.ApprovalFixture.CardTx;
import com.cardsettlement.support.ApprovalFixture.SubmittedClaim;
import com.cardsettlement.support.OracleTestSupport;

/**
 * 승인, 반려 API를 로그인 토큰부터 전표 저장까지 태워 봄.
 */
@AutoConfigureMockMvc
class ClaimApprovalControllerTest extends OracleTestSupport {

    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);

    private static final String CREATED_BY = "TEST-APV-API";
    private static final LocalDateTime APR_3 = LocalDateTime.of(2016, 4, 3, 12, 0);

    private final ApprovalFixture fixture = new ApprovalFixture(OWNER_JDBC, CREATED_BY);

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JwtTokenProvider jwtTokenProvider;

    @AfterAll
    static void deleteCreatedData() {
        try {
            new ApprovalFixture(OWNER_JDBC, CREATED_BY).deleteCreatedData();
        } finally {
            OWNER_DATA_SOURCE.destroy();
        }
    }

    @Test
    @DisplayName("지정 결재자가 승인하면 200과 전표번호를 주고, 전표와 결재 이력의 작업자는 결재자 로그인 ID다")
    void approveByDesignatedApprover() throws Exception {
        SubmittedClaim claim = submittedClaimWithManagerApprover();

        mockMvc.perform(post("/api/claims/{claimId}/approve", claim.claimId())
                        .header("Authorization", bearer(claim.approverId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.claimId").value(claim.claimId()))
                .andExpect(jsonPath("$.claimStatus").value("APPROVED"))
                .andExpect(jsonPath("$.journalEntryId").isNumber())
                .andExpect(jsonPath("$.entryNo").isString())
                .andExpect(jsonPath("$.decidedAt").isString());

        assertThat(OWNER_JDBC.queryForObject("SELECT created_by FROM journal_entry WHERE source_claim_id = ?",
                String.class, claim.claimId())).isEqualTo(claim.approverLoginId());
        assertThat(OWNER_JDBC.queryForObject("SELECT actor_member_id || ':' || created_by FROM approval_history "
                + "WHERE claim_id = ? AND action_type = 'APPROVE'", String.class, claim.claimId()))
                .isEqualTo(claim.approverId() + ":" + claim.approverLoginId());
    }

    @Test
    @DisplayName("이미 승인된 결의를 다시 승인하면 409 CLAIM_NOT_SUBMITTED이고 전표는 1장이다")
    void approveTwice() throws Exception {
        SubmittedClaim claim = submittedClaimWithManagerApprover();
        String token = bearer(claim.approverId());

        mockMvc.perform(post("/api/claims/{claimId}/approve", claim.claimId()).header("Authorization", token))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/claims/{claimId}/approve", claim.claimId()).header("Authorization", token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CLAIM_NOT_SUBMITTED"));

        assertThat(countEntries(claim)).isEqualTo(1);
    }

    @Test
    @DisplayName("APPROVER 권한이 없는 작성자는 보안 필터에서 403 FORBIDDEN, 결의는 그대로다")
    void employeeCannotReachApproval() throws Exception {
        SubmittedClaim claim = submittedClaimWithManagerApprover();

        mockMvc.perform(post("/api/claims/{claimId}/approve", claim.claimId())
                        .header("Authorization", bearer(claim.writerId())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(claimStatus(claim)).isEqualTo("SUBMITTED");
    }

    @Test
    @DisplayName("다른 부서의 부서장(APPROVER)이라도 지정 결재자가 아니면 403 NOT_CLAIM_APPROVER")
    void otherApproverIsRejected() throws Exception {
        SubmittedClaim claim = submittedClaimWithManagerApprover();
        SubmittedClaim other = submittedClaimWithManagerApprover();

        mockMvc.perform(post("/api/claims/{claimId}/approve", claim.claimId())
                        .header("Authorization", bearer(other.approverId())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_CLAIM_APPROVER"));
        mockMvc.perform(post("/api/claims/{claimId}/reject", claim.claimId())
                        .header("Authorization", bearer(other.approverId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"다른 결재자\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_CLAIM_APPROVER"));

        assertThat(claimStatus(claim)).isEqualTo("SUBMITTED");
        assertThat(countEntries(claim)).isZero();
    }

    @Test
    @DisplayName("부서장인 작성자가 자기 결의를 승인하면 403 SELF_APPROVAL_NOT_ALLOWED")
    void selfApprovalIsRejected() throws Exception {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(APR_3, 11000, 10000, 1000));
        fixture.assignManager(claim.departmentCode(), claim.writerId());

        mockMvc.perform(post("/api/claims/{claimId}/approve", claim.claimId())
                        .header("Authorization", bearer(claim.writerId())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SELF_APPROVAL_NOT_ALLOWED"));

        assertThat(countEntries(claim)).isZero();
    }

    @Test
    @DisplayName("반려 사유가 없거나 비었으면 400 fieldErrors.reason, 사유를 넣으면 200 REJECTED이고 전표는 없다")
    void rejectNeedsReason() throws Exception {
        SubmittedClaim claim = submittedClaimWithManagerApprover();
        String token = bearer(claim.approverId());

        mockMvc.perform(post("/api/claims/{claimId}/reject", claim.claimId()).header("Authorization", token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("reason"));
        mockMvc.perform(post("/api/claims/{claimId}/reject", claim.claimId())
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("reason"));
        assertThat(claimStatus(claim)).isEqualTo("SUBMITTED");

        mockMvc.perform(post("/api/claims/{claimId}/reject", claim.claimId())
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"용도를 구체적으로 적어 주세요\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.claimStatus").value("REJECTED"))
                .andExpect(jsonPath("$.journalEntryId").doesNotExist())
                .andExpect(jsonPath("$.entryNo").doesNotExist());

        assertThat(OWNER_JDBC.queryForObject("SELECT reason || ':' || created_by FROM approval_history "
                + "WHERE claim_id = ? AND action_type = 'REJECT'", String.class, claim.claimId()))
                .isEqualTo("용도를 구체적으로 적어 주세요:" + claim.approverLoginId());
        assertThat(countEntries(claim)).isZero();
    }

    @Test
    @DisplayName("토큰 없이 승인하면 401")
    void approveWithoutToken() throws Exception {
        SubmittedClaim claim = submittedClaimWithManagerApprover();

        mockMvc.perform(post("/api/claims/{claimId}/approve", claim.claimId()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        assertThat(claimStatus(claim)).isEqualTo("SUBMITTED");
    }

    private SubmittedClaim submittedClaimWithManagerApprover() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(APR_3, 11000, 10000, 1000));
        fixture.assignManager(claim.departmentCode(), claim.approverId());
        return claim;
    }

    private String bearer(long memberId) {
        return "Bearer " + jwtTokenProvider.createToken(memberId);
    }

    private String claimStatus(SubmittedClaim claim) {
        return OWNER_JDBC.queryForObject("SELECT claim_status FROM expense_claim WHERE claim_id = ?",
                String.class, claim.claimId());
    }

    private int countEntries(SubmittedClaim claim) {
        return OWNER_JDBC.queryForObject("SELECT COUNT(*) FROM journal_entry WHERE source_claim_id = ?",
                Integer.class, claim.claimId());
    }
}
