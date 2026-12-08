package com.cardsettlement.transfer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.web.servlet.MockMvc;

import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.external.ExternalCallClient;
import com.cardsettlement.common.external.ExternalCallException;
import com.cardsettlement.common.external.ExternalSystem;
import com.cardsettlement.common.idempotency.IdempotencyRequest;
import com.cardsettlement.support.FakeBankServer.InquiryMode;
import com.cardsettlement.support.FakeBankServer.RequestMode;
import com.cardsettlement.support.TransferFixture;
import com.cardsettlement.support.TransferFixture.FinanceMember;
import com.cardsettlement.support.TransferTestSupport;
import com.cardsettlement.transfer.dto.BankTransferRequest;
import com.cardsettlement.transfer.dto.BankTransferResponse;
import com.cardsettlement.transfer.dto.TransferItemResponse;
import com.cardsettlement.transfer.dto.TransferRegisterRequest;
import com.cardsettlement.transfer.dto.TransferRegisterResponse;
import com.zaxxer.hikari.HikariDataSource;

/**
 * 이체 응답 불명 처리: 시간 초과는 처리 중, 30초마다 재조회(최대 5회), 은행에 없으면 같은 이체번호로 재전송, [다시 조회].
 * 은행은 네트워크 너머 모의 은행(FakeBankServer). 재조회 주기는 TestClock을 옮겨 직접 부름. 테스트마다 다른 2020년 달.
 */
class TransferInquiryTest extends TransferTestSupport {

    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);
    private static final String CREATED_BY = "TEST-P7I";
    private static final long AMOUNT = 1_000_000L;

    private final TransferFixture fixture = new TransferFixture(OWNER_JDBC, CREATED_BY);

    @Autowired
    TransferService transferService;

    @Autowired
    TransferProcessingService processingService;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    DataSource dataSource;

    @Autowired
    ExternalCallClient externalCallClient;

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
    @DisplayName("[11장] 은행이 이체하고 응답하지 않으면 실패가 아니라 PROCESSING. 30초 뒤 재조회로 DONE, 은행 처리는 1회")
    void noResponseBecomesProcessingThenDone() throws Exception {
        BANK.requestMode(RequestMode.NO_RESPONSE);
        CountDownLatch arrived = BANK.expectRequest();
        String transferNo = executeOne("2020-01");

        // 은행 응답을 기다리는 동안 DB 커넥션을 쥐고 있지 않음(트랜잭션 밖 호출)
        assertThat(arrived.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(((HikariDataSource) dataSource).getHikariPoolMXBean().getActiveConnections()).isZero();
        assertThat(awaitStatus(transferNo, "PROCESSING")).isEqualTo("PROCESSING");
        assertThat(BANK.processCount(transferNo)).isEqualTo(1);
        assertThat(nextInquiryAt(transferNo)).isEqualTo(LocalDateTime.of(2026, 12, 8, 10, 0, 30));
        assertThat(histories(transferNo)).last().isEqualTo("TIMEOUT REQUESTED→PROCESSING null null null");
        mockMvc.perform(get("/api/transfers").param("month", "2020-01")
                        .header("Authorization", financeBearer()))
                .andExpect(jsonPath("$.items[0].status").value("PROCESSING"))
                .andExpect(jsonPath("$.items[0].nextInquiryAt").value("2026-12-08T10:00:30+09:00"))
                .andExpect(jsonPath("$.processingCount").value(1));

        BANK.requestMode(RequestMode.NORMAL);
        clock.advance(Duration.ofSeconds(29));
        processingService.inquireDue();
        assertThat(BANK.getCount(transferNo)).isZero();

        clock.advance(Duration.ofSeconds(1));
        processingService.inquireDue();

        assertThat(transferStatus(transferNo)).isEqualTo("DONE");
        assertThat(inquiryCount(transferNo)).isEqualTo(1);
        assertThat(histories(transferNo)).last().isEqualTo("INQUIRY PROCESSING→DONE 1 200 0000");
        assertThat(BANK.processCount(transferNo)).isEqualTo(1);
        assertThat(BANK.postCount(transferNo)).isEqualTo(1);
        mockMvc.perform(get("/api/transfers/{transferNo}", transferNo)
                        .header("Authorization", financeBearer()))
                .andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.inquiryCount").value(1))
                .andExpect(jsonPath("$.completedAt").value("2026-12-08T10:00:30+09:00"))
                .andExpect(jsonPath("$.history[*].eventType").value(
                        org.hamcrest.Matchers.contains("CREATE", "REQUEST", "TIMEOUT", "INQUIRY")));
    }

    @Test
    @DisplayName("[11장] 은행에 닿지 않은 이체를 10곳에서 동시에 [다시 조회]해 모두 재전송해도 은행 처리는 1회, 상태 변경도 1번")
    void concurrentResendsProcessedOnce() throws Exception {
        BANK.requestMode(RequestMode.LOSE);
        String transferNo = executeOne("2020-02");
        assertThat(awaitStatus(transferNo, "PROCESSING")).isEqualTo("PROCESSING");
        assertThat(BANK.processCount(transferNo)).isZero();

        BANK.requestMode(RequestMode.NORMAL);
        BANK.requestDelay(300);
        BANK.holdInquiriesUntil(10);
        List<Object> results = runConcurrently(10, i -> processingService.inquireManually(transferNo, "finance" + i));

        assertThat(BANK.processCount(transferNo)).isEqualTo(1);
        assertThat(BANK.postCount(transferNo)).isEqualTo(11);
        assertThat(results).allSatisfy(r -> assertThat(((TransferItemResponse) r).status()).isEqualTo("DONE"));
        assertThat(transferStatus(transferNo)).isEqualTo("DONE");
        List<String> histories = histories(transferNo);
        assertThat(histories).filteredOn(h -> h.startsWith("RESEND")).hasSize(10);
        assertThat(histories).filteredOn(h -> h.startsWith("RESEND PROCESSING→DONE")).hasSize(1);
        assertThat(histories).filteredOn(h -> h.startsWith("RESEND DONE→DONE")).hasSize(9);
    }

    @Test
    @DisplayName("[보호 장치 제거] 재전송마다 새 키를 쓰면 이체번호·본문이 같아도 은행이 10번 처리해 100만 원 이체가 1,000만 원 나간다")
    void processedTenTimesWithoutExternalKey() throws Exception {
        String transferNo = "PT20201299000001";
        BankTransferRequest body = new BankTransferRequest(transferNo, "999", "100-000-000001", "001",
                "110-200-300001", "모의카드사 A", BigDecimal.valueOf(AMOUNT), "법인카드 2020-12");

        runConcurrently(10, i -> externalCallClient.post(ExternalSystem.BANK, "/transfers",
                UUID.randomUUID().toString(), body, BankTransferResponse.class));

        assertThat(BANK.processCount(transferNo)).isEqualTo(10);
    }

    @Test
    @DisplayName("[보호 장치 제거] 시간 초과를 실패로 보고 새 이체번호로 다시 보내면 은행이 두 번 처리해 100만 원 이체가 200만 원 나간다")
    void timeoutTreatedAsFailurePaysTwice() {
        BankTransferRequest first = bankRequest("PT20201298000001");
        BankTransferRequest retry = bankRequest("PT20201298000002");
        BANK.requestMode(RequestMode.NO_RESPONSE);

        assertThatThrownBy(() -> externalCallClient.post(ExternalSystem.BANK, "/transfers", first.transferNo(), first,
                BankTransferResponse.class))
                .isInstanceOfSatisfying(ExternalCallException.class, e -> assertThat(e.isNoResponse()).isTrue());
        // 응답이 없었으니 실패라고 보고 같은 청구를 새 이체로 다시 보냄
        BANK.requestMode(RequestMode.NORMAL);
        externalCallClient.post(ExternalSystem.BANK, "/transfers", retry.transferNo(), retry, BankTransferResponse.class);

        assertThat(BANK.processCount(first.transferNo())).isEqualTo(1);
        assertThat(BANK.processCount(retry.transferNo())).isEqualTo(1);
    }

    private BankTransferRequest bankRequest(String transferNo) {
        return new BankTransferRequest(transferNo, "999", "100-000-000001", "001", "110-200-300001", "모의카드사 A",
                BigDecimal.valueOf(AMOUNT), "법인카드 2020-12");
    }

    @Test
    @DisplayName("재조회에서 은행이 모르는 번호(404)면 같은 이체번호로 재전송하고 그 결과로 확정한다. 재전송도 재조회 1회로 셈")
    void notFoundOnInquiryResends() throws Exception {
        BANK.requestMode(RequestMode.LOSE);
        String transferNo = executeOne("2020-03");
        awaitStatus(transferNo, "PROCESSING");

        BANK.requestMode(RequestMode.NORMAL);
        clock.advance(Duration.ofSeconds(30));
        processingService.inquireDue();

        assertThat(transferStatus(transferNo)).isEqualTo("DONE");
        assertThat(inquiryCount(transferNo)).isEqualTo(1);
        assertThat(histories(transferNo)).endsWith(
                "INQUIRY PROCESSING→PROCESSING 1 404 null",
                "RESEND PROCESSING→DONE 1 200 0000");
        assertThat(BANK.processCount(transferNo)).isEqualTo(1);
        // 처음 요청과 재전송의 이체번호·본문이 같음
        assertThat(BANK.receivedBodies(transferNo)).hasSize(2);
        assertThat(BANK.receivedBodies(transferNo).get(0)).isEqualTo(BANK.receivedBodies(transferNo).get(1));
    }

    @Test
    @DisplayName("재조회 5회 동안 확정되지 않으면 MANUAL_CHECK, 그 뒤로는 재조회하지 않는다. [다시 조회]로 DONE")
    void fiveInquiriesThenManualCheck() throws Exception {
        BANK.requestMode(RequestMode.NO_RESPONSE);
        String transferNo = executeOne("2020-04");
        awaitStatus(transferNo, "PROCESSING");
        BANK.inquiryMode(InquiryMode.FAIL_500);

        for (int i = 1; i <= 4; i++) {
            clock.advance(Duration.ofSeconds(30));
            processingService.inquireDue();
            assertThat(transferStatus(transferNo)).isEqualTo("PROCESSING");
            assertThat(inquiryCount(transferNo)).isEqualTo(i);
        }
        assertThat(nextInquiryAt(transferNo)).isEqualTo(LocalDateTime.of(2026, 12, 8, 10, 2, 30));
        clock.advance(Duration.ofSeconds(30));
        processingService.inquireDue();

        assertThat(transferStatus(transferNo)).isEqualTo("MANUAL_CHECK");
        assertThat(inquiryCount(transferNo)).isEqualTo(5);
        assertThat(nextInquiryAt(transferNo)).isNull();
        assertThat(histories(transferNo)).endsWith(
                "INQUIRY PROCESSING→PROCESSING 5 500 null",
                "MANUAL_CHECK PROCESSING→MANUAL_CHECK 5 null null");
        clock.advance(Duration.ofMinutes(5));
        processingService.inquireDue();
        assertThat(BANK.getCount(transferNo)).isEqualTo(5);

        BANK.inquiryMode(InquiryMode.NORMAL);
        mockMvc.perform(post("/api/transfers/{transferNo}/inquiry", transferNo)
                        .header("Authorization", financeBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.inquiryCount").value(5));
        assertThat(histories(transferNo)).last().isEqualTo("MANUAL_INQUIRY MANUAL_CHECK→DONE null 200 0000");
        assertThat(BANK.processCount(transferNo)).isEqualTo(1);
    }

    @Test
    @DisplayName("은행 500(처리됨)은 PROCESSING, 재조회로 DONE. 은행 실패 응답(잔액 부족)은 FAILED로 확정, 다시 조회는 409")
    void serverErrorIsUnknownButFailedIsFinal() throws Exception {
        BANK.requestMode(RequestMode.PROCESS_THEN_500);
        String unknown = executeOne("2020-05");
        assertThat(awaitStatus(unknown, "PROCESSING")).isEqualTo("PROCESSING");
        assertThat(histories(unknown)).last().isEqualTo("RESPONSE REQUESTED→PROCESSING null 500 null");
        BANK.requestMode(RequestMode.NORMAL);
        clock.advance(Duration.ofSeconds(30));
        processingService.inquireDue();
        assertThat(transferStatus(unknown)).isEqualTo("DONE");
        assertThat(BANK.processCount(unknown)).isEqualTo(1);

        BANK.failNewTransfers();
        String failed = executeOne("2020-06");
        assertThat(awaitStatus(failed, "FAILED")).isEqualTo("FAILED");
        Map<String, Object> row = appJdbc.queryForMap("SELECT bank_result_code, bank_result_message, completed_at "
                + "FROM payment_transfer WHERE transfer_no = ?", failed);
        assertThat(row.get("BANK_RESULT_CODE")).isEqualTo("1001");
        assertThat(row.get("BANK_RESULT_MESSAGE")).isEqualTo("잔액 부족");
        assertThat(row.get("COMPLETED_AT")).isNotNull();
        mockMvc.perform(post("/api/transfers/{transferNo}/inquiry", failed)
                        .header("Authorization", financeBearer()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRANSFER_NOT_INQUIRABLE"));
    }

    @Test
    @DisplayName("은행이 400이면 처리하지 않은 것이라 FAILED, 409(같은 번호에 다른 내용)면 MANUAL_CHECK")
    void rejectedRequests() throws Exception {
        BANK.requestMode(RequestMode.REJECT_400);
        String rejected = executeOne("2020-07");
        assertThat(awaitStatus(rejected, "FAILED")).isEqualTo("FAILED");
        assertThat(histories(rejected)).last().isEqualTo("RESPONSE REQUESTED→FAILED null 400 null");

        BANK.requestMode(RequestMode.REJECT_409);
        String conflicted = executeOne("2020-08");
        assertThat(awaitStatus(conflicted, "MANUAL_CHECK")).isEqualTo("MANUAL_CHECK");
        assertThat(histories(conflicted)).last().isEqualTo("RESPONSE REQUESTED→MANUAL_CHECK null 409 null");
        assertThat(lastDetail(conflicted)).isEqualTo("IDEMPOTENCY_KEY_REUSED: 같은 이체번호로 다른 요청이 처리됨");
        assertThat(BANK.processCount(rejected) + BANK.processCount(conflicted)).isZero();
    }

    @Test
    @DisplayName("은행이 DONE이라고 해도 처리 금액이 이체 금액과 다르면 확정하지 않고 MANUAL_CHECK")
    void amountMismatchNeedsManualCheck() throws Exception {
        BANK.requestMode(RequestMode.NO_RESPONSE);
        String transferNo = executeOne("2020-09");
        awaitStatus(transferNo, "PROCESSING");
        BANK.requestMode(RequestMode.NORMAL);
        BANK.amountDiff(transferNo, 1);

        clock.advance(Duration.ofSeconds(30));
        processingService.inquireDue();

        assertThat(transferStatus(transferNo)).isEqualTo("MANUAL_CHECK");
        assertThat(appJdbc.queryForObject("SELECT h.detail_message FROM payment_transfer_history h "
                + "JOIN payment_transfer t ON t.payment_transfer_id = h.payment_transfer_id "
                + "WHERE t.transfer_no = ? AND h.event_type = 'INQUIRY'", String.class, transferNo))
                .isEqualTo("은행 처리 금액 1000001 ≠ 이체 금액 1000000");
    }

    @Test
    @DisplayName("요청 결과를 반영하지 못하고 REQUESTED로 남은 이체는 1분 뒤(기동 때는 바로) PROCESSING으로 돌려 재조회·재전송으로 확정")
    void requestedLeftIsRecovered() throws Exception {
        BANK.requestMode(RequestMode.LOSE);
        String transferNo = executeOne("2020-10");
        awaitStatus(transferNo, "PROCESSING");
        // 은행을 부른 뒤 결과를 저장하기 전에 서버가 죽은 상태를 만듦
        OWNER_JDBC.update("UPDATE payment_transfer SET transfer_status = 'REQUESTED', next_inquiry_at = NULL "
                + "WHERE transfer_no = ?", transferNo);
        BANK.requestMode(RequestMode.NORMAL);

        clock.advance(Duration.ofSeconds(59));
        assertThat(processingService.recoverStaleRequested()).isZero();
        clock.advance(Duration.ofSeconds(1));
        assertThat(processingService.recoverStaleRequested()).isEqualTo(1);
        assertThat(transferStatus(transferNo)).isEqualTo("PROCESSING");
        assertThat(histories(transferNo)).last().isEqualTo("TIMEOUT REQUESTED→PROCESSING null null null");

        clock.advance(Duration.ofSeconds(30));
        processingService.inquireDue();
        assertThat(transferStatus(transferNo)).isEqualTo("DONE");
        assertThat(BANK.processCount(transferNo)).isEqualTo(1);

        // 기동 복구는 시각 조건 없이 남은 REQUESTED 전부
        String onStartup = executeOne("2020-11");
        awaitStatus(onStartup, "DONE");
        OWNER_JDBC.update("UPDATE payment_transfer SET transfer_status = 'REQUESTED' WHERE transfer_no = ?", onStartup);
        processingService.recoverRequested(LocalDateTime.of(2026, 12, 8, 10, 2, 0));
        assertThat(transferStatus(onStartup)).isEqualTo("PROCESSING");
    }

    @Test
    @DisplayName("[다시 조회]에서 은행 조회가 실패하면 502 EXTERNAL_CALL_FAILED, 상태는 그대로 두고 이력은 남김")
    void manualInquiryFailureKeepsStatus() throws Exception {
        BANK.requestMode(RequestMode.NO_RESPONSE);
        String transferNo = executeOne("2020-12");
        awaitStatus(transferNo, "PROCESSING");
        BANK.inquiryMode(InquiryMode.FAIL_500);

        assertThatThrownBy(() -> processingService.inquireManually(transferNo, "finance"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.EXTERNAL_CALL_FAILED));

        assertThat(transferStatus(transferNo)).isEqualTo("PROCESSING");
        assertThat(inquiryCount(transferNo)).isZero();
        assertThat(histories(transferNo)).last()
                .isEqualTo("MANUAL_INQUIRY PROCESSING→PROCESSING null 500 null");
        mockMvc.perform(post("/api/transfers/{transferNo}/inquiry", "PT20990101999999")
                        .header("Authorization", financeBearer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TRANSFER_NOT_FOUND"));
    }

    private String executeOne(String billingMonth) {
        fixture.confirmedMonth(billingMonth.replace("-", ""), Map.of("C01", AMOUNT));
        TransferRegisterRequest body = new TransferRegisterRequest(billingMonth);
        TransferRegisterResponse response = (TransferRegisterResponse) transferService.register(
                new IdempotencyRequest(finance.memberId(), finance.loginId(), UUID.randomUUID().toString(), "POST",
                        "/api/transfers", body), body).getBody();
        // 은행 요청은 다른 재무 담당자의 승인 뒤
        for (TransferItemResponse transfer : response.transfers()) {
            transferService.approve(new IdempotencyRequest(approver.memberId(), approver.loginId(),
                    UUID.randomUUID().toString(), "POST", "/api/transfers/" + transfer.transferNo() + "/approve", null),
                    transfer.transferNo());
        }
        return response.transfers().get(0).transferNo();
    }

    private String lastDetail(String transferNo) {
        return appJdbc.queryForObject("SELECT detail_message FROM (SELECT h.detail_message FROM payment_transfer_history h "
                + "JOIN payment_transfer t ON t.payment_transfer_id = h.payment_transfer_id WHERE t.transfer_no = ? "
                + "ORDER BY h.occurred_at DESC, h.transfer_history_id DESC) WHERE ROWNUM = 1", String.class, transferNo);
    }

    private LocalDateTime nextInquiryAt(String transferNo) {
        return appJdbc.queryForObject("SELECT next_inquiry_at FROM payment_transfer WHERE transfer_no = ?",
                LocalDateTime.class, transferNo);
    }
}
