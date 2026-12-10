package com.cardsettlement.transfer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.external.ExternalCallClient;
import com.cardsettlement.common.external.ExternalCallException;
import com.cardsettlement.common.external.ExternalSystem;
import com.cardsettlement.common.idempotency.IdempotencyRequest;
import com.cardsettlement.support.MockServerTestSupport;
import com.cardsettlement.support.TransferFixture;
import com.cardsettlement.support.TransferFixture.FinanceMember;
import com.cardsettlement.transfer.dto.BankTransferRequest;
import com.cardsettlement.transfer.dto.BankTransferResponse;
import com.cardsettlement.transfer.dto.TransferItemResponse;
import com.cardsettlement.transfer.dto.TransferRegisterRequest;
import com.cardsettlement.transfer.dto.TransferRegisterResponse;

/**
 * 이체 응답 불명 처리를 네트워크 너머 실제 모의 은행(mock-bank 컨테이너)으로 증명. 출금 횟수는 은행의 일자별 내역으로 셈.
 * 테스트마다 다른 2018년 달.
 */
class TransferMockBankTest extends MockServerTestSupport {

    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);
    private static final String CREATED_BY = "TEST-MBK";
    private static final long AMOUNT = 1_000_000L;
    // 메인 서버 응답 제한 3초보다 길게 붙잡음
    private static final int NO_RESPONSE_MILLIS = 4000;

    private final TransferFixture fixture = new TransferFixture(OWNER_JDBC, CREATED_BY);

    @Autowired
    TransferService transferService;

    @Autowired
    TransferProcessingService processingService;

    @Autowired
    ExternalCallClient externalCallClient;

    private FinanceMember finance;
    private FinanceMember approver;

    @BeforeEach
    void setUp() {
        bankNormal();
        clock.setInstant(BASE_TIME);
        finance = fixture.financeMember();
        approver = fixture.financeMember();
    }

    @AfterEach
    void resetBank() {
        bankNormal();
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
    @DisplayName("[11장 실제 모의 은행] 은행이 이체하고 응답하지 않으면 PROCESSING. 30초 뒤 재조회로 DONE, 은행 출금은 1건")
    void noResponseBecomesProcessingThenDone() throws Exception {
        bankMode("NO_RESPONSE", NO_RESPONSE_MILLIS, null, null);
        String transferNo = executeOne("2018-01");

        assertThat(awaitStatus(transferNo, "PROCESSING")).isEqualTo("PROCESSING");
        assertThat(bankRecords(transferNo)).hasSize(1);

        bankNormal();
        clock.advance(Duration.ofSeconds(30));
        processingService.inquireDue();

        assertThat(transferStatus(transferNo)).isEqualTo("DONE");
        assertThat(histories(transferNo)).containsSubsequence(
                "TIMEOUT REQUESTED→PROCESSING null null null",
                "INQUIRY PROCESSING→DONE 1 200 0000");
        assertThat(bankRecords(transferNo)).hasSize(1);
        assertThat(bankAmount(transferNo)).isEqualByComparingTo(BigDecimal.valueOf(AMOUNT));
    }

    @Test
    @DisplayName("[11장 실제 모의 은행] 승인 커밋 뒤 은행에 못 보낸 이체를 10곳에서 동시에 [다시 조회]해 재전송해도 은행 출금은 1건, 상태 변경은 1번, 시도는 모두 이력에 남는다")
    void concurrentResendsProcessedOnce() throws Exception {
        String transferNo = registerOnly("2018-02");
        // 승인은 커밋됐지만 은행 요청 전에 서버가 죽은 상태. 승인 트랜잭션이 쓰는 상태, 승인자, REQUEST 이력까지 같게 만듦
        LocalDateTime approvedAt = now();
        OWNER_JDBC.update("UPDATE payment_transfer SET transfer_status = 'REQUESTED', approved_by = ?, "
                + "approved_at = ?, requested_at = ? WHERE transfer_no = ?",
                approver.loginId(), approvedAt, approvedAt, transferNo);
        OWNER_JDBC.update("INSERT INTO payment_transfer_history (transfer_history_id, payment_transfer_id, event_type, "
                + "from_status, to_status, occurred_at, created_by) SELECT seq_payment_transfer_history.NEXTVAL, "
                + "payment_transfer_id, 'REQUEST', 'PENDING', 'REQUESTED', ?, ? FROM payment_transfer WHERE transfer_no = ?",
                approvedAt, approver.loginId(), transferNo);
        processingService.recoverRequested(now());
        assertThat(transferStatus(transferNo)).isEqualTo("PROCESSING");
        assertThat(bankRecords(transferNo)).isEmpty();

        List<Object> results = runConcurrently(10,
                i -> processingService.inquireManually(transferNo, "finance" + i));

        // 늦게 읽은 요청은 이미 DONE이라 409로 끝날 수 있음. 그 경우 은행을 부르지 않으니 이력도 없음
        List<String> called = new ArrayList<>();
        for (int i = 0; i < results.size(); i++) {
            Object result = results.get(i);
            if (result instanceof TransferItemResponse response) {
                assertThat(response.status()).isEqualTo("DONE");
                called.add("finance" + i);
            } else {
                assertThat(result).isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.TRANSFER_NOT_INQUIRABLE));
            }
        }
        assertThat(called).isNotEmpty();
        assertThat(transferStatus(transferNo)).isEqualTo("DONE");
        assertThat(histories(transferNo)).filteredOn(h -> h.contains("PROCESSING→DONE")).hasSize(1);
        // 반영되지 못한 시도도 누가 했는지와 함께 한 건씩 남아야 사후에 설명 가능. 조회 404 뒤 재전송은 RESEND로 따로 남음
        assertThat(manualAttemptsBy(transferNo)).containsExactlyInAnyOrderElementsOf(called);
        assertThat(histories(transferNo)).filteredOn(h -> h.startsWith("RESEND")).hasSizeLessThanOrEqualTo(called.size());
        assertThat(bankRecords(transferNo)).hasSize(1);
        assertThat(bankAmount(transferNo)).isEqualByComparingTo(BigDecimal.valueOf(AMOUNT));
    }

    @Test
    @DisplayName("[보호 장치 제거, 실제 모의 은행] 시간 초과를 실패로 보고 새 이체번호로 다시 보내면 은행 출금이 2건, 100만 원 이체가 200만 원 나간다")
    void timeoutTreatedAsFailurePaysTwice() {
        BankTransferRequest first = bankRequest("PT20181298000001");
        BankTransferRequest retry = bankRequest("PT20181298000002");
        bankMode("NO_RESPONSE", NO_RESPONSE_MILLIS, null, null);

        assertThatThrownBy(() -> externalCallClient.post(ExternalSystem.BANK, "/transfers", first.transferNo(), first,
                BankTransferResponse.class))
                .isInstanceOfSatisfying(ExternalCallException.class, e -> assertThat(e.isNoResponse()).isTrue());
        // 응답이 없었으니 실패라고 보고 같은 청구를 새 이체로 다시 보냄
        bankNormal();
        externalCallClient.post(ExternalSystem.BANK, "/transfers", retry.transferNo(), retry, BankTransferResponse.class);

        assertThat(bankRecords(first.transferNo())).hasSize(1);
        assertThat(bankRecords(retry.transferNo())).hasSize(1);
        assertThat(bankAmount(first.transferNo()).add(bankAmount(retry.transferNo())))
                .isEqualByComparingTo(BigDecimal.valueOf(AMOUNT * 2));
    }

    private BankTransferRequest bankRequest(String transferNo) {
        return new BankTransferRequest(transferNo, "999", WITHDRAW_ACCOUNT_NO, "001", "110-200-300001", "모의카드사 A",
                BigDecimal.valueOf(AMOUNT), "법인카드 2018-12");
    }

    private String registerOnly(String billingMonth) {
        fixture.confirmedMonth(billingMonth.replace("-", ""), Map.of("C01", AMOUNT));
        TransferRegisterRequest body = new TransferRegisterRequest(billingMonth);
        TransferRegisterResponse response = (TransferRegisterResponse) transferService.register(
                new IdempotencyRequest(finance.memberId(), finance.loginId(), UUID.randomUUID().toString(), "POST",
                        "/api/transfers", body), body).getBody();
        return response.transfers().get(0).transferNo();
    }

    private String executeOne(String billingMonth) {
        String transferNo = registerOnly(billingMonth);
        transferService.approve(new IdempotencyRequest(approver.memberId(), approver.loginId(),
                UUID.randomUUID().toString(), "POST", "/api/transfers/" + transferNo + "/approve", null), transferNo);
        return transferNo;
    }

    private List<String> manualAttemptsBy(String transferNo) {
        return appJdbc.queryForList("SELECT h.created_by FROM payment_transfer_history h JOIN payment_transfer t "
                + "ON t.payment_transfer_id = h.payment_transfer_id WHERE t.transfer_no = ? "
                + "AND h.event_type = 'MANUAL_INQUIRY'", String.class, transferNo);
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).withNano(0);
    }
}
