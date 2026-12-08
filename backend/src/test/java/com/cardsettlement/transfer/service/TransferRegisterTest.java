package com.cardsettlement.transfer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.web.servlet.MockMvc;

import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.idempotency.IdempotencyRequest;
import com.cardsettlement.common.trace.TraceIdFilter;
import com.cardsettlement.support.TransferFixture;
import com.cardsettlement.support.TransferFixture.FinanceMember;
import com.cardsettlement.support.TransferTestSupport;
import com.cardsettlement.transfer.dto.TransferItemResponse;
import com.cardsettlement.transfer.dto.TransferRegisterRequest;
import com.cardsettlement.transfer.dto.TransferRegisterResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 이체 등록: 확정 달만, 금액은 확정 때 받은 청구 총액, 승인 전에는 은행에 보내지 않음, 같은 달 이중 이체 방지, 요청 멱등, 조회 API.
 * 테스트마다 다른 2021년 1~8월을 씀.
 */
class TransferRegisterTest extends TransferTestSupport {

    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);
    private static final String CREATED_BY = "TEST-P7E";

    private final TransferFixture fixture = new TransferFixture(OWNER_JDBC, CREATED_BY);

    @Autowired
    TransferService transferService;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    private FinanceMember finance;
    private FinanceMember approver;

    @BeforeEach
    void setUp() {
        BANK.reset();
        clock.setInstant(BASE_TIME);
        finance = fixture.financeMember();
        approver = fixture.financeMember();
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
    @DisplayName("확정된 달은 카드사별 청구 총액으로 이체를 201 PENDING으로 등록하고 은행에는 보내지 않는다. 다른 재무가 승인한 뒤에만 은행을 불러 DONE이 된다")
    void registersPendingAndSendsOnlyAfterApproval() throws Exception {
        fixture.confirmedMonth("202101", Map.of("C01", 4_520_000L, "C02", 980_000L));
        ResponseEntity<?> response = register("2021-01", UUID.randomUUID().toString());

        assertThat(response.getStatusCode().value()).isEqualTo(201);
        TransferRegisterResponse body = (TransferRegisterResponse) response.getBody();
        assertThat(body.billingMonth()).isEqualTo("2021-01");
        assertThat(body.transfers())
                .extracting(TransferItemResponse::cardCompanyCode, TransferItemResponse::status,
                        TransferItemResponse::createdBy, TransferItemResponse::approvedBy,
                        TransferItemResponse::approvable)
                .containsExactly(tuple("C01", "PENDING", finance.loginId(), null, false),
                        tuple("C02", "PENDING", finance.loginId(), null, false));
        assertThat(body.transfers()).extracting(t -> t.amount().longValueExact()).containsExactly(4_520_000L, 980_000L);
        assertThat(body.transfers().get(0).requestedAt()).isNull();
        String c01 = body.transfers().get(0).transferNo();
        assertThat(c01).matches("PT20261208\\d{6}");
        // 승인 전에는 은행 요청이 없고 요청 복구 대상(REQUESTED)도 아님
        Thread.sleep(300);
        assertThat(BANK.totalPostCount()).isZero();
        assertThat(transferStatus(c01)).isEqualTo("PENDING");
        assertThat(histories(c01)).containsExactly("CREATE null→PENDING null null null");

        MDC.put(TraceIdFilter.MDC_KEY, "trace-p7-execute");
        try {
            for (TransferItemResponse transfer : body.transfers()) {
                approve(transfer.transferNo());
            }
        } finally {
            MDC.remove(TraceIdFilter.MDC_KEY);
        }

        assertThat(awaitStatus(c01, "DONE")).isEqualTo("DONE");
        assertThat(awaitStatus(body.transfers().get(1).transferNo(), "DONE")).isEqualTo("DONE");
        // 입금 계좌는 card_company에서 복사, 출금 계좌는 설정 파일 값
        Map<String, Object> row = appJdbc.queryForMap("SELECT withdraw_bank_code, withdraw_account_no, deposit_bank_code, "
                + "deposit_account_no, deposit_holder_name, bank_transaction_no, bank_result_code, requested_at, "
                + "completed_at, created_by, approved_by FROM payment_transfer WHERE transfer_no = ?", c01);
        assertThat(row.get("WITHDRAW_ACCOUNT_NO")).isEqualTo("100-000-000001");
        assertThat(row.get("DEPOSIT_ACCOUNT_NO")).isEqualTo("110-200-300001");
        assertThat(row.get("DEPOSIT_HOLDER_NAME")).isEqualTo("모의카드사A");
        assertThat(row.get("BANK_TRANSACTION_NO")).isNotNull();
        assertThat(row.get("BANK_RESULT_CODE")).isEqualTo("0000");
        assertThat(row.get("COMPLETED_AT")).isNotNull();
        assertThat(row.get("CREATED_BY")).isEqualTo(finance.loginId());
        assertThat(row.get("APPROVED_BY")).isEqualTo(approver.loginId());
        assertThat(appJdbc.queryForObject("SELECT COUNT(*) FROM payment_transfer WHERE transfer_no = ? "
                + "AND approved_at = requested_at", Integer.class, c01)).isEqualTo(1);
        assertThat(histories(c01)).containsExactly(
                "CREATE null→PENDING null null null",
                "REQUEST PENDING→REQUESTED null null null",
                "RESPONSE REQUESTED→DONE null 200 0000");
        assertThat(historyActors(c01)).containsExactly(finance.loginId(), approver.loginId(), approver.loginId());

        JsonNode sent = BANK.receivedBodies(c01).get(0);
        assertThat(sent.get("amount").asLong()).isEqualTo(4_520_000L);
        assertThat(sent.get("withdrawBankCode").asText()).isEqualTo("999");
        assertThat(sent.get("depositAccountNo").asText()).isEqualTo("110-200-300001");
        assertThat(sent.get("memo").asText()).isEqualTo("법인카드 2021-01");
        // 이체 승인 요청의 traceId가 은행 호출 헤더와 이력까지 이어짐
        assertThat(BANK.receivedTraceIds()).containsOnly("POST trace-p7-execute");
        assertThat(appJdbc.queryForList("SELECT DISTINCT h.trace_id FROM payment_transfer_history h "
                + "JOIN payment_transfer t ON t.payment_transfer_id = h.payment_transfer_id WHERE t.transfer_no = ? "
                + "AND h.event_type <> 'CREATE'", String.class, c01)).containsExactly("trace-p7-execute");
        assertThat(BANK.processCount(c01)).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 Idempotency-Key로 다시 보내면 처음 응답(201)을 그대로 돌려주고 이체를 더 만들지 않는다")
    void sameKeyReturnsFirstResponse() throws Exception {
        fixture.confirmedMonth("202102", Map.of("C01", 1_000_000L));
        String key = UUID.randomUUID().toString();
        TransferRegisterResponse first = (TransferRegisterResponse) register("2021-02", key).getBody();
        String transferNo = first.transfers().get(0).transferNo();

        ResponseEntity<?> replay = register("2021-02", key);

        assertThat(replay.getStatusCode().value()).isEqualTo(201);
        JsonNode replayed = (JsonNode) replay.getBody();
        assertThat(replayed.get("transfers").get(0).get("transferNo").asText()).isEqualTo(transferNo);
        assertThat(replayed.get("transfers").get(0).get("status").asText()).isEqualTo("PENDING");
        assertThat(countTransfers("202102")).isEqualTo(1);
        assertThat(BANK.totalPostCount()).isZero();
    }

    @Test
    @DisplayName("같은 달 이체를 서로 다른 키로 동시에 10번 등록하면 1번만 만들어지고 9번은 409 TRANSFER_ALREADY_EXISTS")
    void concurrentRegistrationsCreateOnce() throws Exception {
        fixture.confirmedMonth("202103", Map.of("C01", 2_000_000L, "C02", 300_000L));

        List<Object> results = runConcurrently(10, i -> register("2021-03", UUID.randomUUID().toString()));

        long created = results.stream().filter(r -> r instanceof ResponseEntity).count();
        List<ErrorCode> errors = results.stream().filter(r -> r instanceof BusinessException)
                .map(r -> ((BusinessException) r).getErrorCode()).toList();
        assertThat(created).isEqualTo(1);
        assertThat(errors).hasSize(9).containsOnly(ErrorCode.TRANSFER_ALREADY_EXISTS);
        List<String> transferNos = transferNos("202103");
        assertThat(transferNos).hasSize(2);
        assertThat(transferNos).allSatisfy(transferNo -> assertThat(transferStatus(transferNo)).isEqualTo("PENDING"));
        // 실패한 9번의 멱등 기록은 지워져 같은 키로 다시 보낼 수 있음
        assertThat(OWNER_JDBC.queryForObject("SELECT COUNT(*) FROM idempotency_record WHERE member_id = ?",
                Integer.class, finance.memberId())).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 키를 동시에 10번 보내도 이체는 한 번만 만들어지고 나머지는 처리 중 409 또는 처음 응답")
    void concurrentSameKeyCreatesOnce() throws Exception {
        fixture.confirmedMonth("202104", Map.of("C01", 700_000L));
        String key = UUID.randomUUID().toString();

        List<Object> results = runConcurrently(10, i -> register("2021-04", key));

        assertThat(results).allSatisfy(r -> {
            if (r instanceof BusinessException e) {
                assertThat(e.getErrorCode()).isEqualTo(ErrorCode.REQUEST_IN_PROGRESS);
            } else {
                assertThat(((ResponseEntity<?>) r).getStatusCode().value()).isEqualTo(201);
            }
        });
        assertThat(transferNos("202104")).hasSize(1);
        assertThat(BANK.totalPostCount()).isZero();
    }

    @Test
    @DisplayName("확정되지 않은 달은 409 CLOSING_NOT_CONFIRMED. 멱등 기록이 지워져 확정 뒤 같은 키로 다시 보내면 등록된다")
    void rejectsUnconfirmedMonth() throws Exception {
        String key = UUID.randomUUID().toString();
        assertThatThrownBy(() -> register("2021-05", key))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CLOSING_NOT_CONFIRMED));
        fixture.closingMonth("202106");
        assertThatThrownBy(() -> register("2021-06", UUID.randomUUID().toString()))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CLOSING_NOT_CONFIRMED));

        fixture.confirmedMonth("202105", Map.of("C01", 50_000L));
        ResponseEntity<?> retried = register("2021-05", key);

        assertThat(retried.getStatusCode().value()).isEqualTo(201);
        assertThat(transferNos("202105")).hasSize(1);
    }

    @Test
    @DisplayName("청구 총액이 0원 이하인 카드사는 이체하지 않고, 미리보기에도 나오지 않는다")
    void skipsZeroBill() throws Exception {
        fixture.confirmedMonth("202107", Map.of("C01", 12_345L, "C02", 0L));

        mockMvc.perform(get("/api/transfers/preview").param("month", "2021-07")
                        .header("Authorization", financeBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalAmount").value(12345))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].cardCompanyCode").value("C01"));
        TransferRegisterResponse body =
                (TransferRegisterResponse) register("2021-07", UUID.randomUUID().toString()).getBody();

        assertThat(body.transfers()).extracting(TransferItemResponse::cardCompanyCode).containsExactly("C01");
    }

    @Test
    @DisplayName("청구월 형식이 틀리면 400 INVALID_REQUEST, field는 billingMonth")
    void rejectsInvalidMonth() {
        assertThatThrownBy(() -> register("2021-7", UUID.randomUUID().toString()))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
                    assertThat(e.getFieldErrors()).extracting(f -> f.field()).containsExactly("billingMonth");
                });
    }

    @Test
    @DisplayName("미리보기, 목록, 상세 조회: 승인 대기는 등록자가 아닌 재무에게만 approvable, 승인 뒤에는 승인자와 이력. 없는 번호 404, 미확정 409, 형식 400")
    void queryApis() throws Exception {
        fixture.confirmedMonth("202108", Map.of("C01", 4_520_000L, "C02", 980_000L));

        mockMvc.perform(get("/api/transfers/preview").param("month", "2021-08")
                        .header("Authorization", financeBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.billingMonth").value("2021-08"))
                .andExpect(jsonPath("$.totalAmount").value(5500000))
                .andExpect(jsonPath("$.items[0].cardCompanyName").value("모의카드사 A"))
                .andExpect(jsonPath("$.items[0].amount").value(4520000))
                .andExpect(jsonPath("$.items[0].depositAccountNo").value("110-200-300001"))
                .andExpect(jsonPath("$.items[0].depositHolderName").value("모의카드사A"))
                .andExpect(jsonPath("$.items[0].transferNo").doesNotExist());
        mockMvc.perform(get("/api/transfers").param("month", "2021-08")
                        .header("Authorization", financeBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.processingCount").value(0));

        TransferRegisterResponse body =
                (TransferRegisterResponse) register("2021-08", UUID.randomUUID().toString()).getBody();
        String c01 = body.transfers().get(0).transferNo();

        // 시드 finance.lee는 등록자가 아니라 승인 버튼이 켜짐. 등록자 본인에게는 꺼짐
        mockMvc.perform(get("/api/transfers").param("month", "2021-08")
                        .header("Authorization", financeBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].status").value("PENDING"))
                .andExpect(jsonPath("$.items[0].createdBy").value(finance.loginId()))
                .andExpect(jsonPath("$.items[0].approvedBy").doesNotExist())
                .andExpect(jsonPath("$.items[0].requestedAt").doesNotExist())
                .andExpect(jsonPath("$.items[0].approvable").value(true))
                .andExpect(jsonPath("$.processingCount").value(0));
        mockMvc.perform(get("/api/transfers/{transferNo}", c01)
                        .header("Authorization", "Bearer " + jwtTokenProvider.createToken(finance.memberId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.approvable").value(false))
                .andExpect(jsonPath("$.history.length()").value(1));

        for (TransferItemResponse transfer : body.transfers()) {
            approve(transfer.transferNo());
        }
        awaitStatus(c01, "DONE");
        awaitStatus(body.transfers().get(1).transferNo(), "DONE");

        mockMvc.perform(get("/api/transfers/preview").param("month", "2021-08")
                        .header("Authorization", financeBearer()))
                .andExpect(jsonPath("$.items[0].transferNo").value(c01))
                .andExpect(jsonPath("$.items[0].transferStatus").value("DONE"));
        mockMvc.perform(get("/api/transfers").param("month", "2021-08")
                        .header("Authorization", financeBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].transferNo").value(c01))
                .andExpect(jsonPath("$.items[0].billingMonth").value("2021-08"))
                .andExpect(jsonPath("$.items[0].status").value("DONE"))
                .andExpect(jsonPath("$.items[0].requestedAt").value("2026-12-08T10:00:00+09:00"))
                .andExpect(jsonPath("$.items[0].createdBy").value(finance.loginId()))
                .andExpect(jsonPath("$.items[0].approvedBy").value(approver.loginId()))
                .andExpect(jsonPath("$.items[0].approvedAt").value("2026-12-08T10:00:00+09:00"))
                .andExpect(jsonPath("$.items[0].approvable").value(false))
                .andExpect(jsonPath("$.processingCount").value(0));
        mockMvc.perform(get("/api/transfers/{transferNo}", c01)
                        .header("Authorization", financeBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value(4520000))
                .andExpect(jsonPath("$.bankResultCode").value("0000"))
                .andExpect(jsonPath("$.history.length()").value(3))
                .andExpect(jsonPath("$.approvedBy").value(approver.loginId()))
                .andExpect(jsonPath("$.history[0].eventType").value("CREATE"))
                .andExpect(jsonPath("$.history[1].eventType").value("REQUEST"))
                .andExpect(jsonPath("$.history[2].eventType").value("RESPONSE"))
                .andExpect(jsonPath("$.history[2].httpStatus").value(200));

        mockMvc.perform(get("/api/transfers/{transferNo}", "PT20990101999999")
                        .header("Authorization", financeBearer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TRANSFER_NOT_FOUND"));
        mockMvc.perform(get("/api/transfers/preview").param("month", "2021-09")
                        .header("Authorization", financeBearer()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CLOSING_NOT_CONFIRMED"));
        mockMvc.perform(get("/api/transfers").param("month", "202108")
                        .header("Authorization", financeBearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("month"));
    }

    private ResponseEntity<?> register(String billingMonth, String key) {
        TransferRegisterRequest body = new TransferRegisterRequest(billingMonth);
        return transferService.register(new IdempotencyRequest(finance.memberId(), finance.loginId(), key, "POST",
                "/api/transfers", body), body);
    }

    private void approve(String transferNo) {
        transferService.approve(new IdempotencyRequest(approver.memberId(), approver.loginId(),
                UUID.randomUUID().toString(), "POST", "/api/transfers/" + transferNo + "/approve", null), transferNo);
    }

    private List<String> historyActors(String transferNo) {
        return appJdbc.queryForList("SELECT h.created_by FROM payment_transfer_history h JOIN payment_transfer t "
                + "ON t.payment_transfer_id = h.payment_transfer_id WHERE t.transfer_no = ? "
                + "ORDER BY h.occurred_at, h.transfer_history_id", String.class, transferNo);
    }

    private int countTransfers(String billingMonth) {
        return OWNER_JDBC.queryForObject("SELECT COUNT(*) FROM payment_transfer WHERE billing_month = ?",
                Integer.class, billingMonth);
    }

    private List<String> transferNos(String billingMonth) {
        return OWNER_JDBC.queryForList("SELECT transfer_no FROM payment_transfer WHERE billing_month = ? "
                + "ORDER BY card_company_code", String.class, billingMonth);
    }
}
