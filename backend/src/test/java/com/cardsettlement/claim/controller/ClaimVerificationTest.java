package com.cardsettlement.claim.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.cardsettlement.auth.security.JwtTokenProvider;
import com.cardsettlement.support.OracleTestSupport;
import com.jayway.jsonpath.JsonPath;

/**
 * 백엔드 B 결의·결재 핵심 시나리오 통합 확인 테스트 (OracleTestSupport).
 * 1) 부서장 본인 결의 → 상위 부서장 결재자 지정 및 결재함 노출
 * 2) 같은 Idempotency-Key로 결의 생성·상신 2회 호출 → 결의 및 SUBMIT 이력 1건 유지
 */
@AutoConfigureMockMvc
class ClaimVerificationTest extends OracleTestSupport {

    private static final String TEST_CREATED_BY = "TEST-CLM-VER";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate appJdbc;

    @Autowired
    JwtTokenProvider jwtTokenProvider;

    @Test
    @DisplayName("부서장 본인 결의는 본인이 아닌 상위 부서장이 결재자로 지정되고 상위 부서장 결재함에 노출된다")
    void departmentManagerOwnClaimRoutesToParentDepartmentManager() throws Exception {
        JdbcTemplate owner = ownerJdbc();
        Long managerId = appJdbc.queryForObject("SELECT member_id FROM member WHERE login_id = 'kim.manager'", Long.class);
        Long parentManagerId = appJdbc.queryForObject("SELECT member_id FROM member WHERE login_id = 'admin'", Long.class);
        Long cardId = appJdbc.queryForObject("SELECT card_id FROM corporate_card WHERE card_ref_no = 'C01-0000000001'", Long.class);
        String managerBearer = "Bearer " + jwtTokenProvider.createToken(managerId);
        String parentManagerBearer = "Bearer " + jwtTokenProvider.createToken(parentManagerId);

        long txId = insertApprovalTransaction(owner, cardId, "CLMVER0001");
        String createKey = UUID.randomUUID().toString();
        String submitKey = UUID.randomUUID().toString();
        Long claimId = null;

        try {
            // 1. 예상 결재자 조회: D110 부서장(kim.manager)의 상위 부서(D100) 부서장(admin)
            mockMvc.perform(get("/api/claims/approver-preview")
                            .header("Authorization", managerBearer))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.approver.id").value(parentManagerId))
                    .andExpect(jsonPath("$.approver.name").value("시스템관리자"));

            // 2. 부서장 본인 결의 생성
            String body = """
                    {
                      "items": [
                        {
                          "cardTransactionId": %d,
                          "accountCode": "811",
                          "purpose": "영업1팀 부서장 식대"
                        }
                      ]
                    }
                    """.formatted(txId);

            MvcResult created = mockMvc.perform(post("/api/claims")
                            .header("Authorization", managerBearer)
                            .header("Idempotency-Key", createKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isCreated())
                    .andReturn();
            claimId = ((Number) JsonPath.read(created.getResponse().getContentAsString(), "$.claimId")).longValue();

            // 3. 상신 시 결재자가 본인이 아닌 상위 부서장(admin)으로 고정됨
            mockMvc.perform(post("/api/claims/{claimId}/submit", claimId)
                            .header("Authorization", managerBearer)
                            .header("Idempotency-Key", submitKey))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.claimStatus").value("SUBMITTED"))
                    .andExpect(jsonPath("$.approver.id").value(parentManagerId))
                    .andExpect(jsonPath("$.approver.name").value("시스템관리자"));

            Long savedApproverId = appJdbc.queryForObject(
                    "SELECT approver_member_id FROM expense_claim WHERE claim_id = ?", Long.class, claimId);
            assertThat(savedApproverId).isEqualTo(parentManagerId).isNotEqualTo(managerId);

            // 4. 상위 부서장 결재함(PENDING)에 해당 결의가 approvable=true로 조회됨
            mockMvc.perform(get("/api/approvals")
                            .header("Authorization", parentManagerBearer)
                            .param("box", "PENDING")
                            .param("size", "100"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[?(@.claimId == " + claimId + ")].approvable", hasItem(true)));
        } finally {
            cleanupClaimData(owner, claimId, managerId, createKey, submitKey, txId);
        }
    }

    @Test
    @DisplayName("동일한 Idempotency-Key로 결의 생성·상신을 두 번 호출해도 동일 응답과 함께 결의·이력이 1건만 유지된다")
    void duplicateSubmitWithSameIdempotencyKeyKeepsSingleClaimAndHistory() throws Exception {
        JdbcTemplate owner = ownerJdbc();
        Long employeeId = appJdbc.queryForObject("SELECT member_id FROM member WHERE login_id = 'kim.employee'", Long.class);
        Long cardId = appJdbc.queryForObject("SELECT card_id FROM corporate_card WHERE card_ref_no = 'C01-0000000007'", Long.class);
        String employeeBearer = "Bearer " + jwtTokenProvider.createToken(employeeId);

        long txId = insertApprovalTransaction(owner, cardId, "CLMVER0002");
        String createKey = UUID.randomUUID().toString();
        String submitKey = UUID.randomUUID().toString();
        Long claimId = null;

        try {
            String body = """
                    {
                      "items": [
                        {
                          "cardTransactionId": %d,
                          "accountCode": "811",
                          "purpose": "중복 상신 멱등성 검증"
                        }
                      ]
                    }
                    """.formatted(txId);

            // 1. 같은 Idempotency-Key로 결의 생성 2회 -> 동일 claimId 반환, DB 1건 유지
            MvcResult firstCreate = mockMvc.perform(post("/api/claims")
                            .header("Authorization", employeeBearer)
                            .header("Idempotency-Key", createKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isCreated())
                    .andReturn();
            claimId = ((Number) JsonPath.read(firstCreate.getResponse().getContentAsString(), "$.claimId")).longValue();

            MvcResult secondCreate = mockMvc.perform(post("/api/claims")
                            .header("Authorization", employeeBearer)
                            .header("Idempotency-Key", createKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isCreated())
                    .andReturn();
            long replayedClaimId = ((Number) JsonPath.read(secondCreate.getResponse().getContentAsString(), "$.claimId")).longValue();

            assertThat(replayedClaimId).isEqualTo(claimId);
            assertThat(appJdbc.queryForObject(
                    "SELECT COUNT(*) FROM expense_claim WHERE writer_member_id = ? AND idempotency_key = ?",
                    Integer.class, employeeId, createKey)).isEqualTo(1);

            // 2. 같은 Idempotency-Key로 결의 상신 2회 -> 동일 200 응답, SUBMIT 이력 1건 유지
            MvcResult firstSubmit = mockMvc.perform(post("/api/claims/{claimId}/submit", claimId)
                            .header("Authorization", employeeBearer)
                            .header("Idempotency-Key", submitKey))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.claimId").value(claimId))
                    .andExpect(jsonPath("$.claimStatus").value("SUBMITTED"))
                    .andReturn();
            long firstApproverId = ((Number) JsonPath.read(firstSubmit.getResponse().getContentAsString(), "$.approver.id")).longValue();

            mockMvc.perform(post("/api/claims/{claimId}/submit", claimId)
                            .header("Authorization", employeeBearer)
                            .header("Idempotency-Key", submitKey))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.claimId").value(claimId))
                    .andExpect(jsonPath("$.claimStatus").value("SUBMITTED"))
                    .andExpect(jsonPath("$.approver.id").value(firstApproverId));

            assertThat(appJdbc.queryForObject(
                    "SELECT COUNT(*) FROM expense_claim WHERE claim_id = ?", Integer.class, claimId))
                    .isEqualTo(1);
            assertThat(appJdbc.queryForObject(
                    "SELECT COUNT(*) FROM approval_history WHERE claim_id = ? AND action_type = 'SUBMIT'",
                    Integer.class, claimId)).isEqualTo(1);
        } finally {
            cleanupClaimData(owner, claimId, employeeId, createKey, submitKey, txId);
        }
    }

    private long insertApprovalTransaction(JdbcTemplate owner, long cardId, String approvalNo) {
        Long txId = owner.queryForObject("SELECT seq_card_transaction.NEXTVAL FROM DUAL", Long.class);
        Timestamp txAt = Timestamp.valueOf(LocalDateTime.of(2026, 12, 5, 12, 30));
        owner.update("""
                INSERT INTO card_transaction (
                       card_transaction_id, card_company_code, approval_no, transaction_type, card_id,
                       transacted_at, total_amount, supply_amount, vat_amount,
                       merchant_name, registered_at, received_at, created_by)
                VALUES (?, 'C01', ?, 'APPROVAL', ?, ?, 33000, 30000, 3000, '확인테스트가맹점', ?, ?, ?)
                """, txId, approvalNo, cardId, txAt, txAt, txAt, TEST_CREATED_BY);
        return txId;
    }

    private void cleanupClaimData(JdbcTemplate owner, Long claimId, long memberId,
                                  String createKey, String submitKey, long txId) {
        if (claimId != null) {
            owner.update("DELETE FROM approval_history WHERE claim_id = ?", claimId);
            owner.update("DELETE FROM expense_claim_item WHERE claim_id = ?", claimId);
            owner.update("DELETE FROM expense_claim_allocation WHERE claim_id = ?", claimId);
            owner.update("DELETE FROM expense_claim WHERE claim_id = ?", claimId);
        }
        owner.update("DELETE FROM idempotency_record WHERE member_id = ? AND idempotency_key IN (?, ?)",
                memberId, createKey, submitKey);
        owner.update("DELETE FROM card_transaction WHERE card_transaction_id = ?", txId);
    }
}
