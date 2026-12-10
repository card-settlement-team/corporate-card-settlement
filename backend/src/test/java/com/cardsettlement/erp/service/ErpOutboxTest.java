package com.cardsettlement.erp.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

import com.cardsettlement.approval.dto.ClaimDecisionResult;
import com.cardsettlement.approval.service.ClaimApprovalService;
import com.cardsettlement.auth.security.JwtTokenProvider;
import com.cardsettlement.common.config.ClockConfig;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.erp.domain.DueOutboxMessage;
import com.cardsettlement.erp.dto.ErpSendResult;
import com.cardsettlement.ledger.service.JournalReversalService;
import com.cardsettlement.support.ApprovalFixture;
import com.cardsettlement.support.ApprovalFixture.CardTx;
import com.cardsettlement.support.ApprovalFixture.SubmittedClaim;
import com.cardsettlement.support.FakeErpServer;
import com.cardsettlement.support.FakeErpServer.Mode;
import com.cardsettlement.support.OracleTestSupport;
import com.cardsettlement.support.TestClock;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * ERP 전송 아웃박스: 승인과 반대 분개 트랜잭션에서 아웃박스 INSERT, 트랜잭션 밖 전송, 재시도 대기, 같은 전표번호 재전송.
 * 모의 ERP(FakeErpServer)를 네트워크 너머에 두고 메인 서버가 실제 HTTP로 부름. 2014년은 다른 테스트가 쓰지 않는 달.
 */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ErpOutboxTest extends OracleTestSupport {

    private static final FakeErpServer ERP = FakeErpServer.start();
    private static final Instant BASE_TIME = Instant.parse("2026-12-08T01:00:00Z");
    private static final LocalDateTime MAR_3 = LocalDateTime.of(2014, 3, 3, 12, 0);
    private static final LocalDateTime MAR_10 = LocalDateTime.of(2014, 3, 10, 9, 0);
    private static final String CREATED_BY = "TEST-ERP-01";
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);

    private final ApprovalFixture fixture = new ApprovalFixture(OWNER_JDBC, CREATED_BY);

    @Autowired
    ClaimApprovalService approvalService;

    @Autowired
    JournalReversalService reversalService;

    @Autowired
    ErpSendService erpSendService;

    @Autowired
    ErpJournalClient erpJournalClient;

    @Autowired
    TransactionTemplate transactionTemplate;

    @Autowired
    JdbcTemplate appJdbc;

    @Autowired
    TestClock clock;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JwtTokenProvider jwtTokenProvider;

    @DynamicPropertySource
    static void erpUrl(DynamicPropertyRegistry registry) {
        registry.add("external.erp-base-url", ERP::baseUrl);
    }

    @BeforeEach
    void reset() {
        ERP.reset();
        clock.setInstant(BASE_TIME);
    }

    // 남은 아웃박스가 다음 테스트의 전송 주기에 섞이지 않게 테스트마다 지움
    @AfterEach
    void deleteCreatedData() {
        fixture.deleteCreatedData();
    }

    @AfterAll
    static void closeOwnerConnection() {
        OWNER_DATA_SOURCE.destroy();
    }

    @Test
    @DisplayName("결의를 승인하면 같은 트랜잭션에서 아웃박스 1건이 PENDING으로 생기고, 전송 본문은 전표의 분개 줄과 같다")
    void approvalEnqueuesPayload() throws Exception {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(MAR_3, 33_000L, 30_000L, 3_000L),
                new CardTx(MAR_3, 5_000L, 5_000L, 0L));

        ClaimDecisionResult approved = approve(claim);

        Map<String, Object> row = outbox(approved.entryNo());
        assertThat(row.get("send_status")).isEqualTo("PENDING");
        assertThat(((Number) row.get("retry_count")).intValue()).isZero();
        assertThat(row.get("next_retry_at")).isNull();

        JsonNode payload = JSON.readTree((String) row.get("payload"));
        assertThat(payload.get("entryNo").asText()).isEqualTo(approved.entryNo());
        assertThat(payload.get("entryType").asText()).isEqualTo("NORMAL");
        assertThat(payload.get("entryDate").asText()).isEqualTo("2026-12-08");
        assertThat(payload.get("accountingMonth").asText()).isEqualTo("2014-03");
        assertThat(payload.get("originalEntryNo").isNull()).isTrue();
        List<String> payloadLines = new ArrayList<>();
        payload.get("lines").forEach(line -> payloadLines.add(line.get("lineNo").asInt() + " "
                + line.get("accountCode").asText() + " " + line.get("debitCredit").asText() + " "
                + line.get("amount").asLong() + " " + line.get("departmentCode").asText()));
        assertThat(payloadLines).containsExactlyElementsOf(journalLines(approved.journalEntryId()));
        // 면세 거래의 부가세 0원 줄은 전표에도 본문에도 없음
        assertThat(payloadLines).hasSize(5);
    }

    @Test
    @DisplayName("예산 부족으로 승인이 롤백되면 아웃박스 행도 남지 않는다")
    void rolledBackApprovalLeavesNoOutbox() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(MAR_3, 11_000L, 10_000L, 1_000L));
        fixture.budget(claim.departmentCode(), "201403", 1_000L);

        assertThatThrownBy(() -> approve(claim))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.BUDGET_INSUFFICIENT));
        assertThat(count("SELECT COUNT(*) FROM outbox_message om JOIN journal_entry je "
                + "ON je.journal_entry_id = om.journal_entry_id WHERE je.source_claim_id = ?", claim.claimId())).isZero();
        assertThat(count("SELECT COUNT(*) FROM journal_entry WHERE source_claim_id = ?", claim.claimId())).isZero();
    }

    @Test
    @DisplayName("ERP 장애 중에도 승인은 성공하고 아웃박스는 재시도 대기, 정상으로 되돌리고 30초 뒤 다시 보내면 전송됨, ERP에는 1건")
    void approvalSucceedsDuringErpFailureAndSendsAfterRecovery() throws Exception {
        ERP.mode(Mode.FAILURE);
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(MAR_3, 11_000L, 10_000L, 1_000L));

        ClaimDecisionResult approved = approve(claim);
        assertThat(approved.claimStatus()).isEqualTo("APPROVED");
        assertThat(ERP.requestCount(approved.entryNo())).isZero();

        erpSendService.sendDue();
        Map<String, Object> failed = outbox(approved.entryNo());
        assertThat(failed.get("send_status")).isEqualTo("RETRY_WAIT");
        assertThat(((Number) failed.get("retry_count")).intValue()).isEqualTo(1);
        assertThat(nextRetryAt(failed)).isEqualTo(now().plusSeconds(30));
        assertThat(failed.get("last_error_message")).isEqualTo("503 ERP_UNAVAILABLE");
        assertThat(ERP.storedCount(approved.entryNo())).isZero();

        ERP.mode(Mode.NORMAL);
        clock.advance(Duration.ofSeconds(29));
        erpSendService.sendDue();
        assertThat(ERP.requestCount(approved.entryNo())).isEqualTo(1);
        assertThat(outbox(approved.entryNo()).get("send_status")).isEqualTo("RETRY_WAIT");

        clock.advance(Duration.ofSeconds(1));
        erpSendService.sendDue();
        Map<String, Object> sent = outbox(approved.entryNo());
        assertThat(sent.get("send_status")).isEqualTo("SENT");
        assertThat(((Timestamp) sent.get("sent_at")).toLocalDateTime()).isEqualTo(now());
        assertThat(sent.get("next_retry_at")).isNull();
        assertThat(ERP.storedCount(approved.entryNo())).isEqualTo(1);
        // 저장해 둔 본문을 바꾸지 않고 JSON으로 보냄
        assertThat(ERP.receivedBody(approved.entryNo())).isEqualTo(sent.get("payload"));
        assertThat(ERP.receivedContentTypes()).allMatch(type -> type.startsWith("application/json"));
    }

    @Test
    @DisplayName("ERP가 저장한 뒤 응답이 늦어 시간 초과면 재시도 대기, 같은 전표번호로 다시 보내면 ERP는 처음 결과를 돌려줘 1건만 남는다")
    void timeoutThenResendStoresOnce() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(MAR_3, 11_000L, 10_000L, 1_000L));
        ClaimDecisionResult approved = approve(claim);
        ERP.mode(Mode.NO_RESPONSE);

        ErpSendResult first = erpSendService.sendDue();

        assertThat(first.retryWait()).isGreaterThanOrEqualTo(1);
        Map<String, Object> waiting = outbox(approved.entryNo());
        assertThat(waiting.get("send_status")).isEqualTo("RETRY_WAIT");
        assertThat((String) waiting.get("last_error_message")).startsWith("응답 없음");
        assertThat(ERP.storedCount(approved.entryNo())).isEqualTo(1);

        ERP.mode(Mode.NORMAL);
        clock.advance(Duration.ofSeconds(30));
        erpSendService.sendDue();

        assertThat(outbox(approved.entryNo()).get("send_status")).isEqualTo("SENT");
        assertThat(ERP.storedCount(approved.entryNo())).isEqualTo(1);
        assertThat(ERP.requestCount(approved.entryNo())).isEqualTo(2);
    }

    @Test
    @DisplayName("전송 작업 5개가 동시에 돌아도 한 곳만 선점해 ERP 요청은 1회, 아웃박스는 SENT")
    void concurrentSendersClaimOnce() throws Exception {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(MAR_3, 11_000L, 10_000L, 1_000L));
        ClaimDecisionResult approved = approve(claim);
        // 먼저 선점한 쪽이 ERP 응답을 기다리는 동안 나머지가 조회하도록 ERP 처리를 늦춤
        ERP.requestDelay(1_000);

        List<Throwable> errors = runConcurrently(5, () -> erpSendService.sendDue());

        assertThat(errors).isEmpty();
        assertThat(ERP.requestCount(approved.entryNo())).isEqualTo(1);
        assertThat(ERP.storedCount(approved.entryNo())).isEqualTo(1);
        assertThat(outbox(approved.entryNo()).get("send_status")).isEqualTo("SENT");
    }

    @Test
    @DisplayName("선점 없이 5개가 각자 읽고 보내면 ERP 요청은 5회, ERP 멱등키 덕에 저장만 1건 (보호 장치를 뺀 경우)")
    void withoutClaimEverySenderCallsErp() throws Exception {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(MAR_3, 11_000L, 10_000L, 1_000L));
        ClaimDecisionResult approved = approve(claim);
        ERP.requestDelay(1_000);

        List<Throwable> errors = runConcurrently(5, () -> {
            Map<String, Object> row = appJdbc.queryForMap("SELECT outbox_message_id, payload FROM outbox_message "
                    + "WHERE entry_no = ? AND send_status = 'PENDING'", approved.entryNo());
            erpJournalClient.send(new DueOutboxMessage(((Number) row.get("outbox_message_id")).longValue(),
                    approved.entryNo(), (String) row.get("payload"), 0));
        });

        assertThat(errors).isEmpty();
        assertThat(ERP.requestCount(approved.entryNo())).isEqualTo(5);
        assertThat(ERP.storedCount(approved.entryNo())).isEqualTo(1);
    }

    @Test
    @DisplayName("선점한 서버가 보내지 못하고 멈추면 선점 기한 2분 동안은 아무도 보내지 않고, 기한이 지나면 다른 주기가 보낸다")
    void expiredLeaseIsSentAgain() throws Exception {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(MAR_3, 11_000L, 10_000L, 1_000L));
        ClaimDecisionResult approved = approve(claim);

        // 선점 커밋 뒤 ERP를 부르기 전에 멈춘 서버
        erpSendService.claimDue(now().plusMinutes(2));
        Map<String, Object> leased = outbox(approved.entryNo());
        assertThat(leased.get("send_status")).isEqualTo("PENDING");
        assertThat(nextRetryAt(leased)).isEqualTo(now().plusMinutes(2));
        // 선점 기한은 다음 재시도 시각이 아니라 화면에 보이지 않음
        mockMvc.perform(finance(get("/api/erp-outbox").param("status", "PENDING").param("size", "100")))
                .andExpect(jsonPath("$.items[?(@.entryNo == '" + approved.entryNo() + "')].nextRetryAt",
                        contains((Object) null)));

        clock.advance(Duration.ofSeconds(119));
        erpSendService.sendDue();
        assertThat(ERP.requestCount(approved.entryNo())).isZero();

        clock.advance(Duration.ofSeconds(1));
        erpSendService.sendDue();
        Map<String, Object> sent = outbox(approved.entryNo());
        assertThat(sent.get("send_status")).isEqualTo("SENT");
        assertThat(((Number) sent.get("retry_count")).intValue()).isZero();
        assertThat(ERP.storedCount(approved.entryNo())).isEqualTo(1);
    }

    @Test
    @DisplayName("반대 분개는 원 전표가 SENT 되기 전에는 보내지 않고 재시도 횟수와 시각도 그대로, 원 전표가 SENT 된 다음 주기에 보낸다")
    void reversalWaitsUntilOriginalSent() throws Exception {
        ERP.mode(Mode.FAILURE);
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(MAR_3, 11_000L, 10_000L, 1_000L));
        ClaimDecisionResult approved = approve(claim);
        erpSendService.sendDue();
        assertThat(outbox(approved.entryNo()).get("send_status")).isEqualTo("RETRY_WAIT");

        fixture.cancel(claim.cardTransactionIds().get(0), MAR_10);
        reversalService.reversePendingCancels(CREATED_BY);
        String reversalNo = appJdbc.queryForObject("SELECT entry_no FROM journal_entry WHERE source_claim_id = ? "
                + "AND entry_type = 'REVERSAL'", String.class, claim.claimId());
        JsonNode reversalPayload = JSON.readTree((String) outbox(reversalNo).get("payload"));
        assertThat(reversalPayload.get("entryType").asText()).isEqualTo("REVERSAL");
        assertThat(reversalPayload.get("originalEntryNo").asText()).isEqualTo(approved.entryNo());

        // 원 전표는 재시도 시각 전, 반대 분개는 원 전표가 SENT가 아니라 둘 다 보내지 않음
        ERP.mode(Mode.NORMAL);
        erpSendService.sendDue();
        assertThat(ERP.requestCount(reversalNo)).isZero();
        Map<String, Object> skipped = outbox(reversalNo);
        assertThat(skipped.get("send_status")).isEqualTo("PENDING");
        assertThat(((Number) skipped.get("retry_count")).intValue()).isZero();
        assertThat(skipped.get("next_retry_at")).isNull();

        clock.advance(Duration.ofSeconds(30));
        erpSendService.sendDue();
        assertThat(outbox(approved.entryNo()).get("send_status")).isEqualTo("SENT");
        assertThat(outbox(reversalNo).get("send_status")).isEqualTo("PENDING");

        erpSendService.sendDue();
        assertThat(outbox(reversalNo).get("send_status")).isEqualTo("SENT");
        List<String> order = ERP.receivedEntryNos().stream()
                .filter(no -> no.equals(approved.entryNo()) || no.equals(reversalNo)).toList();
        assertThat(order).containsExactly(approved.entryNo(), approved.entryNo(), reversalNo);
    }

    @Test
    @DisplayName("503 말고 400, 409도 재시도 대기로 두고, 간격은 30초에서 두 배씩 늘어 10분에서 멈춘다")
    void everyErrorRetriesWithBackoff() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(MAR_3, 11_000L, 10_000L, 1_000L));
        ClaimDecisionResult approved = approve(claim);
        List<Mode> modes = List.of(Mode.FAILURE, Mode.REJECT_400, Mode.REJECT_409, Mode.FAILURE, Mode.FAILURE,
                Mode.FAILURE, Mode.FAILURE);
        List<String> errors = List.of("503 ERP_UNAVAILABLE", "400 INVALID_REQUEST", "409 IDEMPOTENCY_KEY_REUSED",
                "503 ERP_UNAVAILABLE", "503 ERP_UNAVAILABLE", "503 ERP_UNAVAILABLE", "503 ERP_UNAVAILABLE");
        List<Long> delaySeconds = List.of(30L, 60L, 120L, 240L, 480L, 600L, 600L);

        for (int i = 0; i < modes.size(); i++) {
            ERP.mode(modes.get(i));
            erpSendService.sendDue();

            Map<String, Object> row = outbox(approved.entryNo());
            assertThat(row.get("send_status")).isEqualTo("RETRY_WAIT");
            assertThat(((Number) row.get("retry_count")).intValue()).isEqualTo(i + 1);
            assertThat(row.get("last_error_message")).isEqualTo(errors.get(i));
            LocalDateTime next = nextRetryAt(row);
            assertThat(Duration.between(now(), next).getSeconds()).isEqualTo(delaySeconds.get(i));
            clock.setInstant(next.atZone(ClockConfig.ZONE).toInstant());
        }
        assertThat(ERP.requestCount(approved.entryNo())).isEqualTo(modes.size());
    }

    @Test
    @DisplayName("ERP가 응답하지 않으면 이번 주기를 멈추고 남은 전표는 재시도 횟수를 그대로 둔 채 다음 주기에 보낸다")
    void noResponseStopsCycle() {
        List<String> entryNos = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            entryNos.add(approve(fixture.submittedClaim(new CardTx(MAR_3, 11_000L, 10_000L, 1_000L))).entryNo());
        }
        ERP.mode(Mode.NO_RESPONSE);

        ErpSendResult result = erpSendService.sendDue();

        // 무응답 1건(약 3초)에서 멈춤. 멈추지 않으면 3건 × 3초 동안 스케줄러 스레드를 붙잡음
        assertThat(result.retryWait()).isEqualTo(1);
        assertThat(result.deferred()).isEqualTo(2);
        assertThat(outbox(entryNos.get(0)).get("send_status")).isEqualTo("RETRY_WAIT");
        for (String later : entryNos.subList(1, 3)) {
            Map<String, Object> row = outbox(later);
            assertThat(row.get("send_status")).isEqualTo("PENDING");
            assertThat(((Number) row.get("retry_count")).intValue()).isZero();
            // 선점을 풀어 다음 주기에 바로 대상
            assertThat(row.get("next_retry_at")).isNull();
            assertThat(ERP.requestCount(later)).isZero();
        }

        ERP.mode(Mode.NORMAL);
        erpSendService.sendDue();
        assertThat(outbox(entryNos.get(1)).get("send_status")).isEqualTo("SENT");
        assertThat(outbox(entryNos.get(2)).get("send_status")).isEqualTo("SENT");
    }

    @Test
    @DisplayName("연속 실패로 재시도 횟수가 6이 되는 순간 장기 실패 error 로그를 한 번만 남긴다")
    void longFailureLogsErrorOnce(CapturedOutput output) {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(MAR_3, 11_000L, 10_000L, 1_000L));
        ClaimDecisionResult approved = approve(claim);
        OWNER_JDBC.update("UPDATE outbox_message SET retry_count = 4 WHERE entry_no = ?", approved.entryNo());
        ERP.mode(Mode.FAILURE);
        String alert = "ERP 전송 장기 실패 entryNo=" + approved.entryNo();

        erpSendService.sendDue();
        assertThat(output.getOut()).doesNotContain(alert);

        for (int i = 0; i < 2; i++) {
            clock.setInstant(nextRetryAt(outbox(approved.entryNo())).atZone(ClockConfig.ZONE).toInstant());
            erpSendService.sendDue();
        }

        assertThat(((Number) outbox(approved.entryNo()).get("retry_count")).intValue()).isEqualTo(7);
        assertThat(output.getOut().split(java.util.regex.Pattern.quote(alert), -1)).hasSize(2);
        assertThat(output.getOut()).contains("ERROR").contains(alert + " 재시도 횟수=6 오류=503 ERP_UNAVAILABLE");
    }

    @Test
    @DisplayName("재시도 횟수는 컬럼 한도 999에서 멈추고 전송은 계속 재시도한다")
    void retryCountStopsAtColumnLimit() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(MAR_3, 11_000L, 10_000L, 1_000L));
        ClaimDecisionResult approved = approve(claim);
        OWNER_JDBC.update("UPDATE outbox_message SET retry_count = 999 WHERE entry_no = ?", approved.entryNo());
        ERP.mode(Mode.FAILURE);

        erpSendService.sendDue();

        Map<String, Object> row = outbox(approved.entryNo());
        assertThat(row.get("send_status")).isEqualTo("RETRY_WAIT");
        assertThat(((Number) row.get("retry_count")).intValue()).isEqualTo(999);
        assertThat(nextRetryAt(row)).isEqualTo(now().plusMinutes(10));
    }

    @Test
    @DisplayName("승인 트랜잭션에서 ERP를 바로 부르면 ERP 장애 때 승인이 실패하고, 승인이 롤백돼도 ERP에는 전표가 남는다 (보호 장치를 뺀 경우)")
    void callingErpInsideApprovalBreaksApproval() {
        SubmittedClaim down = fixture.submittedClaim(new CardTx(MAR_3, 11_000L, 10_000L, 1_000L));
        ERP.mode(Mode.FAILURE);

        assertThatThrownBy(() -> approveAndCallErpInside(down, new AtomicReference<>(), false))
                .hasMessageContaining("ERP 전송 실패");
        assertThat(claimStatus(down.claimId())).isEqualTo("SUBMITTED");
        assertThat(count("SELECT COUNT(*) FROM journal_entry WHERE source_claim_id = ?", down.claimId())).isZero();

        SubmittedClaim later = fixture.submittedClaim(new CardTx(MAR_3, 22_000L, 20_000L, 2_000L));
        ERP.mode(Mode.NORMAL);
        AtomicReference<String> entryNo = new AtomicReference<>();

        assertThatThrownBy(() -> approveAndCallErpInside(later, entryNo, true))
                .hasMessageContaining("승인 뒤 단계 실패");
        assertThat(count("SELECT COUNT(*) FROM journal_entry WHERE source_claim_id = ?", later.claimId())).isZero();
        assertThat(ERP.storedCount(entryNo.get())).isEqualTo(1);
    }

    @Test
    @DisplayName("ERP 전송 현황 API는 상태로 거르고, 재시도 대기 건의 다음 재시도 시각과 마지막 오류를 보여 준다")
    void listApi() throws Exception {
        SubmittedClaim waitingClaim = fixture.submittedClaim(new CardTx(MAR_3, 11_000L, 10_000L, 1_000L));
        String waiting = approve(waitingClaim).entryNo();
        ERP.mode(Mode.FAILURE);
        erpSendService.sendDue();
        SubmittedClaim pendingClaim = fixture.submittedClaim(new CardTx(MAR_3, 22_000L, 20_000L, 2_000L));
        String pending = approve(pendingClaim).entryNo();
        String waitingFilter = "$.items[?(@.entryNo == '" + waiting + "')]";

        mockMvc.perform(finance(get("/api/erp-outbox").param("status", "RETRY_WAIT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.items[*].sendStatus", not(hasItem("PENDING"))))
                .andExpect(jsonPath(waitingFilter + ".retryCount", contains(1)))
                .andExpect(jsonPath(waitingFilter + ".lastErrorMessage", contains("503 ERP_UNAVAILABLE")))
                .andExpect(jsonPath(waitingFilter + ".nextRetryAt", contains("2026-12-08T10:00:30+09:00")))
                .andExpect(jsonPath(waitingFilter + ".sentAt", contains((Object) null)))
                .andExpect(jsonPath(waitingFilter + ".journalEntryId", contains(entryId(waiting).intValue())));

        mockMvc.perform(finance(get("/api/erp-outbox").param("status", "PENDING").param("size", "100")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].entryNo", hasItem(pending)))
                .andExpect(jsonPath("$.items[?(@.entryNo == '" + waiting + "')]", empty()));
    }

    @Test
    @DisplayName("없는 상태, 범위 밖 page와 size는 400이고 재무 권한이 없으면 403")
    void listApiRejectsInvalidQuery() throws Exception {
        expectFieldError(get("/api/erp-outbox").param("status", "FAILED"), "status");
        expectFieldError(get("/api/erp-outbox").param("page", "0"), "page");
        expectFieldError(get("/api/erp-outbox").param("size", "101"), "size");

        Long employeeId = appJdbc.queryForObject(
                "SELECT member_id FROM member WHERE login_id = 'lee.employee'", Long.class);
        mockMvc.perform(get("/api/erp-outbox").header("Authorization", "Bearer " + jwtTokenProvider.createToken(employeeId)))
                .andExpect(status().isForbidden());
    }

    // DEC-40에서 버린 방식 재현: 승인 트랜잭션 안에서 아웃박스 본문으로 ERP를 바로 부름
    private void approveAndCallErpInside(SubmittedClaim claim, AtomicReference<String> entryNo, boolean failAfterSend) {
        transactionTemplate.executeWithoutResult(status -> {
            ClaimDecisionResult approved = approve(claim);
            entryNo.set(approved.entryNo());
            Map<String, Object> row = appJdbc.queryForMap("SELECT outbox_message_id, payload FROM outbox_message "
                    + "WHERE entry_no = ?", approved.entryNo());
            ErpJournalClient.Result result = erpJournalClient.send(new DueOutboxMessage(
                    ((Number) row.get("outbox_message_id")).longValue(), approved.entryNo(), (String) row.get("payload"), 0));
            if (!result.accepted()) {
                throw new IllegalStateException("ERP 전송 실패로 승인 취소: " + result.errorMessage());
            }
            if (failAfterSend) {
                throw new IllegalStateException("승인 뒤 단계 실패");
            }
        });
    }

    private ClaimDecisionResult approve(SubmittedClaim claim) {
        return approvalService.approve(claim.claimId(), claim.approverId(), claim.approverLoginId());
    }

    private Map<String, Object> outbox(String entryNo) {
        return appJdbc.queryForMap("SELECT send_status, retry_count, next_retry_at, sent_at, last_error_message, payload "
                + "FROM outbox_message WHERE entry_no = ?", entryNo);
    }

    private List<String> journalLines(long journalEntryId) {
        return appJdbc.query("SELECT line_no, account_code, debit_credit_type, amount, department_code FROM journal_line "
                        + "WHERE journal_entry_id = ? ORDER BY line_no",
                (rs, i) -> rs.getInt(1) + " " + rs.getString(2) + " " + rs.getString(3) + " " + rs.getLong(4) + " "
                        + rs.getString(5), journalEntryId);
    }

    private Long entryId(String entryNo) {
        return appJdbc.queryForObject("SELECT journal_entry_id FROM journal_entry WHERE entry_no = ?", Long.class, entryNo);
    }

    private String claimStatus(long claimId) {
        return appJdbc.queryForObject("SELECT claim_status FROM expense_claim WHERE claim_id = ?", String.class, claimId);
    }

    private int count(String sql, Object... args) {
        return appJdbc.queryForObject(sql, Integer.class, args);
    }

    private static LocalDateTime nextRetryAt(Map<String, Object> row) {
        return ((Timestamp) row.get("next_retry_at")).toLocalDateTime();
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }

    private MockHttpServletRequestBuilder finance(MockHttpServletRequestBuilder request) {
        Long financeId = appJdbc.queryForObject("SELECT member_id FROM member WHERE login_id = 'finance.lee'", Long.class);
        return request.header("Authorization", "Bearer " + jwtTokenProvider.createToken(financeId));
    }

    private void expectFieldError(MockHttpServletRequestBuilder request, String field) throws Exception {
        mockMvc.perform(finance(request))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value(field));
    }

    private static List<Throwable> runConcurrently(int threads, Runnable task) throws Exception {
        CyclicBarrier start = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await(30, TimeUnit.SECONDS);
                    task.run();
                    return null;
                }));
            }
            List<Throwable> errors = new ArrayList<>();
            for (Future<?> future : futures) {
                try {
                    future.get(60, TimeUnit.SECONDS);
                } catch (java.util.concurrent.ExecutionException e) {
                    errors.add(e.getCause());
                }
            }
            return errors;
        } finally {
            pool.shutdownNow();
        }
    }
}
