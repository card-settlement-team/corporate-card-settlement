package com.cardsettlement.erp.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.cardsettlement.approval.dto.ClaimDecisionResult;
import com.cardsettlement.approval.service.ClaimApprovalService;
import com.cardsettlement.support.ApprovalFixture;
import com.cardsettlement.support.ApprovalFixture.CardTx;
import com.cardsettlement.support.ApprovalFixture.SubmittedClaim;
import com.cardsettlement.support.MockServerTestSupport;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * ERP 전표 전송을 네트워크 너머 실제 모의 ERP(mock-erp 컨테이너)로 증명. 저장 건수와 받은 요청 수는 모의 ERP 조회로 셈.
 */
class ErpOutboxMockErpTest extends MockServerTestSupport {

    private static final LocalDateTime MAR_3 = LocalDateTime.of(2013, 3, 3, 12, 0);
    private static final String CREATED_BY = "TEST-ERP-MK";
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);

    private final ApprovalFixture fixture = new ApprovalFixture(OWNER_JDBC, CREATED_BY);

    @Autowired
    ClaimApprovalService approvalService;

    @Autowired
    ErpSendService erpSendService;

    @BeforeEach
    void setUp() {
        erpMode("NORMAL");
        clock.setInstant(BASE_TIME);
        // 전송 주기는 전표 ID 순으로 20건만 선점. 다른 테스트가 남긴 대기 행이 있으면 이 테스트 전표가 빠질 수 있음
        assertThat(appJdbc.queryForObject("SELECT COUNT(*) FROM outbox_message WHERE send_status IN ('PENDING', "
                + "'RETRY_WAIT')", Integer.class)).as("다른 테스트가 남긴 대기 아웃박스").isZero();
    }

    // 남은 아웃박스가 다음 테스트의 전송 주기에 섞이지 않게 테스트마다 지움
    @AfterEach
    void cleanUp() {
        erpMode("NORMAL");
        fixture.deleteCreatedData();
    }

    @AfterAll
    static void closeOwnerConnection() {
        OWNER_DATA_SOURCE.destroy();
    }

    @Test
    @DisplayName("[실제 모의 ERP] ERP 503 장애 중에도 승인은 성공하고 아웃박스는 재시도 대기, 30초 뒤 다시 보내면 SENT, ERP에는 1건")
    void approvalSucceedsDuringErpFailureAndSendsAfterRecovery() {
        erpMode("FAILURE");
        ClaimDecisionResult approved = approve(fixture.submittedClaim(new CardTx(MAR_3, 11_000L, 10_000L, 1_000L)));
        assertThat(approved.claimStatus()).isEqualTo("APPROVED");

        erpSendService.sendDue();
        Map<String, Object> failed = outbox(approved.entryNo());
        assertThat(failed.get("send_status")).isEqualTo("RETRY_WAIT");
        assertThat(((Number) failed.get("retry_count")).intValue()).isEqualTo(1);
        assertThat(failed.get("last_error_message")).isEqualTo("503 ERP_UNAVAILABLE");
        assertThat(erpJournals(approved.entryNo())).isEmpty();

        erpMode("NORMAL");
        clock.advance(Duration.ofSeconds(30));
        erpSendService.sendDue();

        assertThat(outbox(approved.entryNo()).get("send_status")).isEqualTo("SENT");
        assertThat(erpJournals(approved.entryNo())).singleElement()
                .satisfies(journal -> {
                    assertThat(journal.entryType()).isEqualTo("NORMAL");
                    assertThat(journal.requestCount()).isEqualTo(1);
                });
    }

    @Test
    @DisplayName("[실제 모의 ERP] ERP가 저장한 뒤 SENT 반영 전에 서버가 멈춰 같은 전표를 다시 보내도 ERP는 처음 결과를 돌려줘 1건만 남는다")
    void resendWithSameEntryNoStoresOnce() {
        ClaimDecisionResult approved = approve(fixture.submittedClaim(new CardTx(MAR_3, 11_000L, 10_000L, 1_000L)));
        erpSendService.sendDue();
        assertThat(outbox(approved.entryNo()).get("send_status")).isEqualTo("SENT");

        // ERP는 받았지만 우리 쪽 SENT 반영 전에 서버가 멈춘 상태. 다음 주기가 같은 전표를 다시 보냄
        OWNER_JDBC.update("UPDATE outbox_message SET send_status = 'PENDING', sent_at = NULL WHERE entry_no = ?",
                approved.entryNo());
        erpSendService.sendDue();

        assertThat(outbox(approved.entryNo()).get("send_status")).isEqualTo("SENT");
        assertThat(erpJournals(approved.entryNo())).singleElement()
                .satisfies(journal -> assertThat(journal.requestCount()).isEqualTo(2));
    }

    @Test
    @DisplayName("[실제 모의 ERP] 같은 전표번호로 본문이 다르면 ERP가 409로 거절, 아웃박스는 재시도 대기로 남고 ERP의 처음 전표는 그대로")
    void differentPayloadWithSameEntryNoIsRejected() throws Exception {
        ClaimDecisionResult approved = approve(fixture.submittedClaim(new CardTx(MAR_3, 11_000L, 10_000L, 1_000L)));
        erpSendService.sendDue();
        String sentPayload = (String) outbox(approved.entryNo()).get("payload");

        // 보낸 뒤 본문이 바뀐 상태. 첫 분개 줄 금액을 1원 늘림
        ObjectNode payload = (ObjectNode) JSON.readTree(sentPayload);
        ObjectNode firstLine = (ObjectNode) payload.get("lines").get(0);
        firstLine.put("amount", firstLine.get("amount").asLong() + 1);
        String changed = JSON.writeValueAsString(payload);
        OWNER_JDBC.update("UPDATE outbox_message SET send_status = 'PENDING', sent_at = NULL, payload = ? "
                + "WHERE entry_no = ?", changed, approved.entryNo());
        erpSendService.sendDue();

        Map<String, Object> rejected = outbox(approved.entryNo());
        assertThat(rejected.get("send_status")).isEqualTo("RETRY_WAIT");
        assertThat(rejected.get("last_error_message")).isEqualTo("409 IDEMPOTENCY_KEY_REUSED");
        assertThat(nextRetryAt(rejected)).isEqualTo(now().plusSeconds(30));
        // 다른 본문으로 덮어쓰지 않음. 받은 요청 수도 처음 1건 그대로
        assertThat(erpJournals(approved.entryNo())).singleElement()
                .satisfies(journal -> assertThat(journal.requestCount()).isEqualTo(1));
    }

    private ClaimDecisionResult approve(SubmittedClaim claim) {
        return approvalService.approve(claim.claimId(), claim.approverId(), claim.approverLoginId());
    }

    private Map<String, Object> outbox(String entryNo) {
        return appJdbc.queryForMap("SELECT send_status, retry_count, next_retry_at, last_error_message, payload "
                + "FROM outbox_message WHERE entry_no = ?", entryNo);
    }

    private static LocalDateTime nextRetryAt(Map<String, Object> row) {
        return ((Timestamp) row.get("next_retry_at")).toLocalDateTime();
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }
}
