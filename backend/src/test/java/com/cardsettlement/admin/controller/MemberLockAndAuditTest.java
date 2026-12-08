package com.cardsettlement.admin.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.cardsettlement.auth.security.JwtTokenProvider;
import com.cardsettlement.support.OracleTestSupport;
import com.jayway.jsonpath.JsonPath;

/**
 * DEC-47 통합 증명 테스트: 로그인 5회 실패 잠금, 관리자 잠금 해제, 감사 이력 기록·조회 및 수정 불가(ORA-41900).
 */
@AutoConfigureMockMvc
class MemberLockAndAuditTest extends OracleTestSupport {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate appJdbc;

    @Autowired
    JwtTokenProvider jwtTokenProvider;

    @Test
    @DisplayName("로그인 5회 연속 실패 시 계정이 잠기고 ACCOUNT_LOCK 이력이 남으며, 관리자 해제 후 다시 로그인된다")
    void loginLockAndAdminUnlockFlow() throws Exception {
        JdbcTemplate owner = ownerJdbc();
        Long adminId = appJdbc.queryForObject("SELECT member_id FROM member WHERE login_id = 'admin'", Long.class);
        Long targetId = appJdbc.queryForObject("SELECT member_id FROM member WHERE login_id = 'hwang.employee'", Long.class);
        String adminBearer = "Bearer " + jwtTokenProvider.createToken(adminId);

        try {
            // 1~4회 실패 -> 401 LOGIN_FAILED
            for (int i = 1; i <= 4; i++) {
                mockMvc.perform(post("/api/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"loginId\":\"hwang.employee\",\"password\":\"wrongpass\"}"))
                        .andExpect(status().isUnauthorized())
                        .andExpect(jsonPath("$.code").value("LOGIN_FAILED"));
            }

            // 5회 실패 -> 401 ACCOUNT_LOCKED + ACCOUNT_LOCK 이력
            mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"loginId\":\"hwang.employee\",\"password\":\"wrongpass\"}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));

            // 잠긴 계정은 올바른 비밀번호여도 401 ACCOUNT_LOCKED
            mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"loginId\":\"hwang.employee\",\"password\":\"password1234\"}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));

            // 관리자 잠금 해제 -> 200 + ACCOUNT_UNLOCK 이력
            mockMvc.perform(put("/api/admin/members/" + targetId + "/unlock")
                            .header("Authorization", adminBearer))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.memberId").value(targetId))
                    .andExpect(jsonPath("$.locked").value(false))
                    .andExpect(jsonPath("$.loginFailCount").value(0));

            // 이미 풀린 계정 다시 해제 -> 409 ACCOUNT_NOT_LOCKED
            mockMvc.perform(put("/api/admin/members/" + targetId + "/unlock")
                            .header("Authorization", adminBearer))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ACCOUNT_NOT_LOCKED"));

            // 해제 후 정상 로그인
            mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"loginId\":\"hwang.employee\",\"password\":\"password1234\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.accessToken").isNotEmpty());

            // 감사 이력 조회 (ACCOUNT_UNLOCK, ACCOUNT_LOCK 순서)
            mockMvc.perform(get("/api/admin/member-audit-histories")
                            .header("Authorization", adminBearer)
                            .param("memberId", String.valueOf(targetId)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalCount").value(2))
                    .andExpect(jsonPath("$.items[0].eventType").value("ACCOUNT_UNLOCK"))
                    .andExpect(jsonPath("$.items[0].actorLoginId").value("admin"))
                    .andExpect(jsonPath("$.items[1].eventType").value("ACCOUNT_LOCK"))
                    .andExpect(jsonPath("$.items[1].actorLoginId").value("SYSTEM"));

            // 수정 불가 테이블 증명: CCS_APP으로 member_audit_history DELETE 시 ORA-41900
            assertThatThrownBy(() -> appJdbc.update(
                    "DELETE FROM member_audit_history WHERE target_member_id = ?", targetId))
                    .isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("ORA-41900");
        } finally {
            owner.update("DELETE FROM member_audit_history WHERE target_member_id = ?", targetId);
            owner.update("UPDATE member SET login_fail_count = 0, locked_at = NULL WHERE member_id = ?", targetId);
        }
    }

    @Test
    @DisplayName("권한 변경 시 ROLE_CHANGE 감사 이력이 남고 동일 권한 재요청 시 이력이 추가되지 않는다")
    void roleChangeAuditHistory() throws Exception {
        JdbcTemplate owner = ownerJdbc();
        Long adminId = appJdbc.queryForObject("SELECT member_id FROM member WHERE login_id = 'admin'", Long.class);
        Long targetId = appJdbc.queryForObject("SELECT member_id FROM member WHERE login_id = 'kwon.employee'", Long.class);
        String adminBearer = "Bearer " + jwtTokenProvider.createToken(adminId);

        try {
            mockMvc.perform(put("/api/admin/members/" + targetId + "/roles")
                            .header("Authorization", adminBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"roles\":[\"EMPLOYEE\",\"FINANCE\"]}"))
                    .andExpect(status().isOk());

            // 동일 권한 재요청 -> 이력 추가 없음
            mockMvc.perform(put("/api/admin/members/" + targetId + "/roles")
                            .header("Authorization", adminBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"roles\":[\"FINANCE\",\"EMPLOYEE\"]}"))
                    .andExpect(status().isOk());

            Integer count = appJdbc.queryForObject(
                    "SELECT COUNT(*) FROM member_audit_history WHERE target_member_id = ? AND event_type = 'ROLE_CHANGE'",
                    Integer.class, targetId);
            assertThat(count).isEqualTo(1);
        } finally {
            owner.update("DELETE FROM member_audit_history WHERE target_member_id = ?", targetId);
            owner.update("DELETE FROM member_role WHERE member_id = ?", targetId);
            owner.update("INSERT INTO member_role (member_id, role_code, created_by) VALUES (?, 'EMPLOYEE', 'SYSTEM')", targetId);
        }
    }

    @Test
    @DisplayName("동일 계정에 틀린 비밀번호로 동시에 10회 로그인 실패해도 풀 고갈 없이 401 응답, 5회 잠금 및 ACCOUNT_LOCK 1건만 남는다")
    void concurrentTenFailedLoginsLockExactlyOnce() throws Exception {
        JdbcTemplate owner = ownerJdbc();
        Long targetId = appJdbc.queryForObject("SELECT member_id FROM member WHERE login_id = 'choi.employee'", Long.class);
        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);

        try {
            List<Future<MvcResult>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return mockMvc.perform(post("/api/auth/login")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"loginId\":\"choi.employee\",\"password\":\"wrongpass\"}"))
                            .andReturn();
                }));
            }
            ready.await();
            start.countDown();

            for (Future<MvcResult> future : futures) {
                MvcResult result = future.get();
                assertThat(result.getResponse().getStatus()).isEqualTo(401);
                String code = JsonPath.read(result.getResponse().getContentAsString(), "$.code");
                assertThat(code).isIn("LOGIN_FAILED", "ACCOUNT_LOCKED");
            }

            Integer failCount = appJdbc.queryForObject(
                    "SELECT login_fail_count FROM member WHERE member_id = ?", Integer.class, targetId);
            Timestamp lockedAt = appJdbc.queryForObject(
                    "SELECT locked_at FROM member WHERE member_id = ?", Timestamp.class, targetId);
            Integer lockAuditCount = appJdbc.queryForObject(
                    "SELECT COUNT(*) FROM member_audit_history WHERE target_member_id = ? AND event_type = 'ACCOUNT_LOCK'",
                    Integer.class, targetId);

            assertThat(failCount).isEqualTo(5);
            assertThat(lockedAt).isNotNull();
            assertThat(lockAuditCount).isEqualTo(1);
        } finally {
            pool.shutdownNow();
            owner.update("DELETE FROM member_audit_history WHERE target_member_id = ?", targetId);
            owner.update("UPDATE member SET login_fail_count = 0, locked_at = NULL WHERE member_id = ?", targetId);
        }
    }
}
