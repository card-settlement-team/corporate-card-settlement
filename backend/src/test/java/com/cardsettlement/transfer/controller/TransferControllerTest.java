package com.cardsettlement.transfer.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import com.cardsettlement.support.TransferFixture;
import com.cardsettlement.support.TransferFixture.FinanceMember;
import com.cardsettlement.support.TransferTestSupport;
import com.jayway.jsonpath.JsonPath;

/**
 * 이체 등록과 승인 API를 로그인 토큰, Idempotency-Key 헤더부터 이체 저장, 모의 은행 호출까지 태워 봄.
 * 테스트마다 다른 2021년 9~12월, 2018년 10월을 씀.
 */
class TransferControllerTest extends TransferTestSupport {

    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);
    private static final String CREATED_BY = "TEST-PAY-API";

    private final TransferFixture fixture = new TransferFixture(OWNER_JDBC, CREATED_BY);

    @Autowired
    MockMvc mockMvc;

    private FinanceMember finance;

    @BeforeEach
    void setUp() {
        BANK.reset();
        clock.setInstant(BASE_TIME);
        finance = fixture.financeMember();
    }

    @AfterAll
    static void deleteCreatedData() throws InterruptedException {
        try {
            new TransferFixture(OWNER_JDBC, CREATED_BY).deleteCreatedData();
        } finally {
            OWNER_DATA_SOURCE.destroy();
        }
    }

    @Test
    @DisplayName("재무가 확정된 달을 등록하면 201 PENDING이고 은행에 보내지 않는다. 같은 키로 다시 보내면 같은 응답이고 이체는 1건이다")
    void registerAndReplay() throws Exception {
        fixture.confirmedMonth("202109", Map.of("C01", 1_200_000L));
        String key = UUID.randomUUID().toString();

        MvcResult first = register(finance, key, "2021-09")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.billingMonth").value("2021-09"))
                .andExpect(jsonPath("$.transfers[0].cardCompanyCode").value("C01"))
                .andExpect(jsonPath("$.transfers[0].amount").value(1_200_000))
                .andExpect(jsonPath("$.transfers[0].status").value("PENDING"))
                .andExpect(jsonPath("$.transfers[0].createdBy").value(finance.loginId()))
                .andExpect(jsonPath("$.transfers[0].approvedBy").doesNotExist())
                .andExpect(jsonPath("$.transfers[0].approvable").value(false))
                .andReturn();
        String transferNo = JsonPath.read(first.getResponse().getContentAsString(), "$.transfers[0].transferNo");

        register(finance, key, "2021-09")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.transfers[0].transferNo").value(transferNo))
                .andExpect(jsonPath("$.transfers[0].status").value("PENDING"));

        assertThat(countTransfers("202109")).isEqualTo(1);
        assertThat(transferStatus(transferNo)).isEqualTo("PENDING");
        assertThat(BANK.totalPostCount()).isZero();
        assertThat(appJdbc.queryForObject("SELECT created_by FROM payment_transfer WHERE transfer_no = ?",
                String.class, transferNo)).isEqualTo(finance.loginId());
        assertThat(appJdbc.queryForObject("SELECT member_id || ':' || created_by || ':' || response_status "
                + "FROM idempotency_record WHERE idempotency_key = ?", String.class, key))
                .isEqualTo(finance.memberId() + ":" + finance.loginId() + ":201");
    }

    @Test
    @DisplayName("등록자가 승인하면 403, 다른 재무가 승인하면 202 REQUESTED 뒤 DONE. 같은 키는 처음 응답, 새 키로 또 승인하면 409, 없는 번호 404")
    void approveApi() throws Exception {
        fixture.confirmedMonth("201810", Map.of("C01", 640_000L));
        FinanceMember approver = fixture.financeMember();
        MvcResult registered = register(finance, UUID.randomUUID().toString(), "2018-10")
                .andExpect(status().isCreated()).andReturn();
        String transferNo = JsonPath.read(registered.getResponse().getContentAsString(), "$.transfers[0].transferNo");

        String selfKey = UUID.randomUUID().toString();
        approve(finance, selfKey, transferNo)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SELF_TRANSFER_APPROVAL_NOT_ALLOWED"));
        // 4xx는 멱등 기록에 남기지 않음. 같은 키로 다시 보내도 다시 판단해 403
        approve(finance, selfKey, transferNo)
                .andExpect(status().isForbidden());
        assertThat(transferStatus(transferNo)).isEqualTo("PENDING");

        String key = UUID.randomUUID().toString();
        approve(approver, key, transferNo)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.transferNo").value(transferNo))
                .andExpect(jsonPath("$.status").value("REQUESTED"))
                .andExpect(jsonPath("$.createdBy").value(finance.loginId()))
                .andExpect(jsonPath("$.approvedBy").value(approver.loginId()))
                .andExpect(jsonPath("$.approvedAt").value("2026-12-08T10:00:00+09:00"))
                .andExpect(jsonPath("$.requestedAt").value("2026-12-08T10:00:00+09:00"))
                .andExpect(jsonPath("$.approvable").value(false));
        assertThat(awaitStatus(transferNo, "DONE")).isEqualTo("DONE");

        approve(approver, key, transferNo)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("REQUESTED"));
        approve(approver, UUID.randomUUID().toString(), transferNo)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRANSFER_NOT_APPROVABLE"));
        approve(approver, UUID.randomUUID().toString(), "PT20990101999999")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TRANSFER_NOT_FOUND"));
        mockMvc.perform(post("/api/transfers/{transferNo}/approve", transferNo)
                        .header("Authorization", bearer(approver)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("Idempotency-Key"));

        assertThat(BANK.postCount(transferNo)).isEqualTo(1);
        assertThat(appJdbc.queryForObject("SELECT response_status FROM idempotency_record WHERE idempotency_key = ?",
                Integer.class, key)).isEqualTo(202);
    }

    @Test
    @DisplayName("다른 재무가 같은 키를 보내도 앞사람의 응답을 받지 않고, 이미 만든 달이라 409 TRANSFER_ALREADY_EXISTS")
    void idempotencyKeyIsPerMember() throws Exception {
        fixture.confirmedMonth("202110", Map.of("C01", 300_000L));
        FinanceMember other = fixture.financeMember();
        String key = UUID.randomUUID().toString();

        register(finance, key, "2021-10").andExpect(status().isCreated());
        register(other, key, "2021-10")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRANSFER_ALREADY_EXISTS"));

        assertThat(countTransfers("202110")).isEqualTo(1);
    }

    @Test
    @DisplayName("Idempotency-Key가 없거나 UUID가 아니거나 청구월이 없으면 400이고 이체를 만들지 않는다")
    void rejectsInvalidRequest() throws Exception {
        fixture.confirmedMonth("202111", Map.of("C01", 500_000L));

        mockMvc.perform(post("/api/transfers")
                        .header("Authorization", bearer(finance))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"billingMonth\":\"2021-11\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("Idempotency-Key"));
        register(finance, "not-a-uuid", "2021-11")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("Idempotency-Key"));
        mockMvc.perform(post("/api/transfers")
                        .header("Authorization", bearer(finance))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("billingMonth"));

        assertThat(countTransfers("202111")).isZero();
    }

    @Test
    @DisplayName("확정되지 않은 달은 409 CLOSING_NOT_CONFIRMED, 같은 키로 확정 뒤 다시 보내면 등록된다")
    void notConfirmedMonth() throws Exception {
        String key = UUID.randomUUID().toString();

        register(finance, key, "2021-12")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CLOSING_NOT_CONFIRMED"));

        fixture.confirmedMonth("202112", Map.of("C01", 80_000L));
        register(finance, key, "2021-12").andExpect(status().isCreated());

        assertThat(countTransfers("202112")).isEqualTo(1);
    }

    @Test
    @DisplayName("FINANCE 권한이 없는 직원은 403 FORBIDDEN, 토큰이 없으면 401")
    void financeOnly() throws Exception {
        Long employeeId = appJdbc.queryForObject("SELECT member_id FROM member WHERE login_id = 'kim.employee'", Long.class);

        mockMvc.perform(post("/api/transfers")
                        .header("Authorization", "Bearer " + jwtTokenProvider.createToken(employeeId))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"billingMonth\":\"2021-12\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(post("/api/transfers/{transferNo}/approve", "PT20990101999999")
                        .header("Authorization", "Bearer " + jwtTokenProvider.createToken(employeeId))
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(post("/api/transfers")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"billingMonth\":\"2021-12\"}"))
                .andExpect(status().isUnauthorized());
    }

    private ResultActions register(FinanceMember member, String key, String billingMonth) throws Exception {
        return mockMvc.perform(post("/api/transfers")
                .header("Authorization", bearer(member))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"billingMonth\":\"" + billingMonth + "\"}"));
    }

    private ResultActions approve(FinanceMember member, String key, String transferNo) throws Exception {
        return mockMvc.perform(post("/api/transfers/{transferNo}/approve", transferNo)
                .header("Authorization", bearer(member))
                .header("Idempotency-Key", key));
    }

    private String bearer(FinanceMember member) {
        return "Bearer " + jwtTokenProvider.createToken(member.memberId());
    }

    private int countTransfers(String billingMonth) {
        return appJdbc.queryForObject("SELECT COUNT(*) FROM payment_transfer WHERE billing_month = ?",
                Integer.class, billingMonth);
    }
}
