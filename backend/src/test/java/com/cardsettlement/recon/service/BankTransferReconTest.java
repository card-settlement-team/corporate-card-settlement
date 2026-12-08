package com.cardsettlement.recon.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.web.servlet.MockMvc;

import com.cardsettlement.common.idempotency.IdempotencyRequest;
import com.cardsettlement.recon.dto.ReconResultResponse;
import com.cardsettlement.support.FakeBankServer.InquiryMode;
import com.cardsettlement.support.FakeBankServer.ListMode;
import com.cardsettlement.support.FakeBankServer.RequestMode;
import com.cardsettlement.support.TransferFixture;
import com.cardsettlement.support.TransferFixture.FinanceMember;
import com.cardsettlement.support.TransferTestSupport;
import com.cardsettlement.transfer.dto.TransferItemResponse;
import com.cardsettlement.transfer.dto.TransferRegisterRequest;
import com.cardsettlement.transfer.dto.TransferRegisterResponse;
import com.cardsettlement.transfer.service.TransferProcessingService;
import com.cardsettlement.transfer.service.TransferService;

/**
 * 은행 이체 대사: 은행 일자별 이체 내역과 우리 이체 기록을 이체번호로 맞춰 금액, 상태를 비교.
 * 은행은 네트워크 너머 모의 은행(FakeBankServer). 이체일은 TestClock으로 정하고, 테스트마다 다른 2019년 날짜와 달.
 */
@ExtendWith(OutputCaptureExtension.class)
class BankTransferReconTest extends TransferTestSupport {

    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);
    private static final String CREATED_BY = "TEST-P8R";
    private static final String WITHDRAW_ACCOUNT_NO = "100-000-000001";
    // FakeBankServer.addExternalTransfer가 넣는 입금 계좌
    private static final String EXTERNAL_DEPOSIT_ACCOUNT_NO = "999-999-999999";

    private final TransferFixture fixture = new TransferFixture(OWNER_JDBC, CREATED_BY);

    @Autowired
    TransferService transferService;

    @Autowired
    TransferProcessingService processingService;

    @Autowired
    BankTransferReconService reconService;

    @Autowired
    MockMvc mockMvc;

    private FinanceMember finance;
    private FinanceMember approver;

    @BeforeEach
    void setUp() {
        BANK.reset();
        BANK.clock(clock);
        finance = fixture.financeMember();
        approver = fixture.financeMember();
    }

    @AfterAll
    static void deleteCreatedData() throws InterruptedException {
        try {
            OWNER_JDBC.update("DELETE FROM recon_result WHERE recon_type = 'BANK_TRANSFER' AND base_key LIKE '2019%'");
            new TransferFixture(OWNER_JDBC, CREATED_BY).deleteCreatedData();
        } finally {
            OWNER_DATA_SOURCE.destroy();
        }
    }

    @Test
    @DisplayName("이체번호, 금액, 상태가 모두 맞으면 일치. 일치 행도 1회차로 남고 결과 조회로 같은 내용")
    void allMatched() throws Exception {
        at("2019-02-11T10:00:00");
        List<String> transferNos = execute("2019-01", Map.of("C01", 4_520_000L, "C02", 980_000L));
        awaitStatus(transferNos.get(0), "DONE");
        awaitStatus(transferNos.get(1), "DONE");

        mockMvc.perform(post("/api/reconciliations/bank-transfers")
                        .header("Authorization", financeBearer())
                        .param("date", "2019-02-11"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reconType").value("BANK_TRANSFER"))
                .andExpect(jsonPath("$.baseKey").value("2019-02-11"))
                .andExpect(jsonPath("$.runNo").value(1))
                .andExpect(jsonPath("$.matchCount").value(2))
                .andExpect(jsonPath("$.mismatchCount").value(0))
                .andExpect(jsonPath("$.items[0].level").value("DETAIL"))
                .andExpect(jsonPath("$.items[0].cardCompanyCode").value("C01"))
                .andExpect(jsonPath("$.items[0].transferNo").value(transferNos.get(0)))
                .andExpect(jsonPath("$.items[0].expectedAmount").value(4520000))
                .andExpect(jsonPath("$.items[0].actualAmount").value(4520000))
                .andExpect(jsonPath("$.items[0].differenceAmount").value(0))
                .andExpect(jsonPath("$.items[0].expectedStatus").value("DONE"))
                .andExpect(jsonPath("$.items[0].actualStatus").value("DONE"))
                .andExpect(jsonPath("$.items[0].matched").value(true))
                .andExpect(jsonPath("$.items[0].mismatchReason").doesNotExist());

        mockMvc.perform(get("/api/reconciliations/bank-transfers")
                        .header("Authorization", financeBearer())
                        .param("date", "2019-02-11"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.runNo").value(1))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[1].transferNo").value(transferNos.get(1)));
        assertThat(rowCount("20190211")).isEqualTo(2);
    }

    @Test
    @DisplayName("[11장] 은행 기록의 금액을 1원 바꾸면 이체 대사가 AMOUNT_DIFF로 잡음. 차이는 은행 − 우리 = 1")
    void bankRecordDiffIsDetected() throws Exception {
        at("2019-03-11T10:00:00");
        String transferNo = execute("2019-02", Map.of("C01", 1_000_000L)).get(0);
        awaitStatus(transferNo, "DONE");
        BANK.amountDiff(transferNo, 1);

        mockMvc.perform(post("/api/reconciliations/bank-transfers")
                        .header("Authorization", financeBearer())
                        .param("date", "2019-03-11"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matchCount").value(0))
                .andExpect(jsonPath("$.mismatchCount").value(1))
                .andExpect(jsonPath("$.items[0].expectedAmount").value(1000000))
                .andExpect(jsonPath("$.items[0].actualAmount").value(1000001))
                .andExpect(jsonPath("$.items[0].differenceAmount").value(1))
                .andExpect(jsonPath("$.items[0].matched").value(false))
                .andExpect(jsonPath("$.items[0].mismatchReason").value("AMOUNT_DIFF"));
    }

    @Test
    @DisplayName("[11장] 우리는 MANUAL_CHECK, 은행은 DONE이면 STATUS_DIFF. 대사는 이체 상태를 바꾸지 않고, 다시 조회 뒤 2회차는 일치")
    void manualCheckIsDetectedThenResolvedByInquiry() throws Exception {
        at("2019-04-11T10:00:00");
        BANK.requestMode(RequestMode.NO_RESPONSE);
        String transferNo = execute("2019-03", Map.of("C01", 2_000_000L)).get(0);
        awaitStatus(transferNo, "PROCESSING");
        BANK.inquiryMode(InquiryMode.FAIL_500);
        for (int i = 0; i < 5; i++) {
            clock.advance(Duration.ofSeconds(30));
            processingService.inquireDue();
        }
        assertThat(transferStatus(transferNo)).isEqualTo("MANUAL_CHECK");

        ReconResultResponse first = reconService.reconcile("2019-04-11", CREATED_BY);
        assertThat(first.items()).extracting(ReconResultResponse.Item::expectedStatus,
                        ReconResultResponse.Item::actualStatus, ReconResultResponse.Item::mismatchReason)
                .containsExactly(tuple("MANUAL_CHECK", "DONE", "STATUS_DIFF"));
        assertThat(transferStatus(transferNo)).isEqualTo("MANUAL_CHECK");

        BANK.inquiryMode(InquiryMode.NORMAL);
        TransferItemResponse inquired = processingService.inquireManually(transferNo, CREATED_BY);
        assertThat(inquired.status()).isEqualTo("DONE");

        ReconResultResponse second = reconService.reconcile("2019-04-11", CREATED_BY);
        assertThat(second.runNo()).isEqualTo(2);
        assertThat(second.matchCount()).isEqualTo(1);
        // 수정 불가 테이블이라 1회차는 그대로 남고 회차로 골라 볼 수 있음
        mockMvc.perform(get("/api/reconciliations/bank-transfers")
                        .header("Authorization", financeBearer())
                        .param("date", "2019-04-11").param("runNo", "1"))
                .andExpect(jsonPath("$.runNo").value(1))
                .andExpect(jsonPath("$.items[0].mismatchReason").value("STATUS_DIFF"));
        assertThat(BANK.processCount(transferNo)).isEqualTo(1);
    }

    @Test
    @DisplayName("은행에 닿지 않은 이체는 ONLY_OURS, 은행에만 있는 이체는 ONLY_EXTERNAL. 은행이 400으로 거절한 FAILED는 일치")
    void onlyOursOnlyExternalAndRejected() throws Exception {
        at("2019-05-13T10:00:00");
        BANK.requestMode(RequestMode.LOSE);
        String lost = execute("2019-04", Map.of("C01", 700_000L)).get(0);
        awaitStatus(lost, "PROCESSING");
        BANK.requestMode(RequestMode.REJECT_400);
        String rejected = execute("2019-05", Map.of("C01", 800_000L)).get(0);
        awaitStatus(rejected, "FAILED");
        BANK.addExternalTransfer("PT99990513999999", WITHDRAW_ACCOUNT_NO, 300_000L);

        ReconResultResponse result = reconService.reconcile("2019-05-13", CREATED_BY);

        assertThat(result.items()).extracting(ReconResultResponse.Item::transferNo,
                        ReconResultResponse.Item::cardCompanyCode, ReconResultResponse.Item::expectedStatus,
                        ReconResultResponse.Item::actualStatus, ReconResultResponse.Item::mismatchReason)
                .containsExactlyInAnyOrder(
                        tuple(lost, "C01", "PROCESSING", null, "ONLY_OURS"),
                        tuple(rejected, "C01", "FAILED", null, null),
                        tuple("PT99990513999999", null, null, "DONE", "ONLY_EXTERNAL"));
        assertThat(result.matchCount()).isEqualTo(1);
        assertThat(result.mismatchCount()).isEqualTo(2);
        assertThat(result.items()).filteredOn(item -> lost.equals(item.transferNo()))
                .extracting(item -> item.differenceAmount().longValueExact()).containsExactly(-700_000L);
    }

    @Test
    @DisplayName("자정 직전 요청이 다음 날 재전송으로 처리되면 처리일 대사에서 이체번호로 찾아 일치. 요청일 대사에는 ONLY_OURS로 남음")
    void transferProcessedNextDayIsMatchedByTransferNo() throws Exception {
        at("2019-06-10T23:59:50");
        BANK.requestMode(RequestMode.LOSE);
        String transferNo = execute("2019-06", Map.of("C02", 450_000L)).get(0);
        awaitStatus(transferNo, "PROCESSING");
        BANK.requestMode(RequestMode.NORMAL);
        clock.advance(Duration.ofSeconds(40));
        processingService.inquireDue();
        assertThat(transferStatus(transferNo)).isEqualTo("DONE");

        ReconResultResponse processedDay = reconService.reconcile("2019-06-11", CREATED_BY);
        assertThat(processedDay.items()).extracting(ReconResultResponse.Item::transferNo,
                        ReconResultResponse.Item::expectedStatus, ReconResultResponse.Item::matched)
                .containsExactly(tuple(transferNo, "DONE", true));

        ReconResultResponse requestedDay = reconService.reconcile("2019-06-10", CREATED_BY);
        assertThat(requestedDay.items()).extracting(ReconResultResponse.Item::transferNo,
                        ReconResultResponse.Item::mismatchReason)
                .containsExactly(tuple(transferNo, "ONLY_OURS"));
    }

    @Test
    @DisplayName("같은 날 대사를 10번 동시에 실행하면 회차 1~10이 하나씩 생기고 회차마다 이체 수만큼만 남음")
    void concurrentReconciliationsGetSeparateRuns() throws Exception {
        at("2019-07-10T10:00:00");
        List<String> transferNos = execute("2019-07", Map.of("C01", 1_230_000L, "C02", 45_000L));
        awaitStatus(transferNos.get(0), "DONE");
        awaitStatus(transferNos.get(1), "DONE");

        List<Object> results = runConcurrently(10, i -> reconService.reconcile("2019-07-10", CREATED_BY).runNo());

        assertThat(results).allMatch(Integer.class::isInstance);
        assertThat(results).containsExactlyInAnyOrder(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        List<Integer> rowsPerRun = appJdbc.queryForList("SELECT COUNT(*) FROM recon_result WHERE recon_type = "
                + "'BANK_TRANSFER' AND base_key = '20190710' GROUP BY run_no", Integer.class);
        assertThat(rowsPerRun).hasSize(10).containsOnly(2);
    }

    @Test
    @DisplayName("은행 내역을 못 받거나 날짜가 다른 응답이면 502이고 대사 결과를 남기지 않음")
    void bankFailureLeavesNoResult() throws Exception {
        at("2019-08-12T10:00:00");
        String transferNo = execute("2019-08", Map.of("C01", 10_000L)).get(0);
        awaitStatus(transferNo, "DONE");

        BANK.listMode(ListMode.FAIL_500);
        mockMvc.perform(post("/api/reconciliations/bank-transfers")
                        .header("Authorization", financeBearer())
                        .param("date", "2019-08-12"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("EXTERNAL_CALL_FAILED"));
        BANK.listMode(ListMode.WRONG_DATE);
        mockMvc.perform(post("/api/reconciliations/bank-transfers")
                        .header("Authorization", financeBearer())
                        .param("date", "2019-08-12"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("EXTERNAL_CALL_FAILED"));

        assertThat(rowCount("20190812")).isZero();
        mockMvc.perform(get("/api/reconciliations/bank-transfers")
                        .header("Authorization", financeBearer())
                        .param("date", "2019-08-12"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RECON_RESULT_NOT_FOUND"));
    }

    @Test
    @DisplayName("은행 금액이 원 미만이거나 이체번호가 30자를 넘으면 502, 저장 0. 형식 오류 로그에 계좌번호를 남기지 않음")
    void invalidBankItemIsRejectedWithoutAccountInLog(CapturedOutput output) throws Exception {
        at("2019-10-10T10:00:00");
        BANK.addExternalTransfer("PT99991010000001", WITHDRAW_ACCOUNT_NO, new BigDecimal("1000.5"));
        mockMvc.perform(post("/api/reconciliations/bank-transfers")
                        .header("Authorization", financeBearer())
                        .param("date", "2019-10-10"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("EXTERNAL_CALL_FAILED"));
        assertThat(rowCount("20191010")).isZero();
        assertThat(output).contains("사유=금액 오류").doesNotContain(EXTERNAL_DEPOSIT_ACCOUNT_NO);

        BANK.reset();
        BANK.clock(clock);
        BANK.addExternalTransfer("PT" + "9".repeat(29), WITHDRAW_ACCOUNT_NO, 1_000L);
        mockMvc.perform(post("/api/reconciliations/bank-transfers")
                        .header("Authorization", financeBearer())
                        .param("date", "2019-10-10"))
                .andExpect(status().isBadGateway());
        assertThat(rowCount("20191010")).isZero();
        assertThat(output).contains("사유=이체번호 길이 초과");
    }

    @Test
    @DisplayName("은행에만 있는 이체가 1,001건이어도 1,000건씩 나눠 찾아 모두 ONLY_EXTERNAL로 남김")
    void moreThanThousandBankOnlyTransfers() {
        at("2019-11-11T10:00:00");
        for (int i = 1; i <= 1001; i++) {
            BANK.addExternalTransfer(String.format("PT9999111100%04d", i), WITHDRAW_ACCOUNT_NO, 1_000L);
        }

        ReconResultResponse result = reconService.reconcile("2019-11-11", CREATED_BY);

        assertThat(result.mismatchCount()).isEqualTo(1001);
        assertThat(result.items()).extracting(ReconResultResponse.Item::mismatchReason).containsOnly("ONLY_EXTERNAL");
    }

    @Test
    @DisplayName("날짜 형식이 틀리면 400, 이체도 은행 내역도 없는 날은 회차 없이 빈 결과")
    void invalidDateAndEmptyDay() throws Exception {
        at("2019-09-10T10:00:00");
        mockMvc.perform(post("/api/reconciliations/bank-transfers")
                        .header("Authorization", financeBearer())
                        .param("date", "2019-13-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("date"));

        mockMvc.perform(post("/api/reconciliations/bank-transfers")
                        .header("Authorization", financeBearer())
                        .param("date", "2019-09-09"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.runNo").value(0))
                .andExpect(jsonPath("$.items.length()").value(0));
        assertThat(rowCount("20190909")).isZero();
    }

    private void at(String koreanTime) {
        clock.setInstant(Instant.parse(koreanTime + "+09:00"));
    }

    private List<String> execute(String billingMonth, Map<String, Long> billTotals) {
        fixture.confirmedMonth(billingMonth.replace("-", ""), billTotals);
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
        return response.transfers().stream().map(TransferItemResponse::transferNo).toList();
    }

    private int rowCount(String baseKey) {
        return appJdbc.queryForObject("SELECT COUNT(*) FROM recon_result WHERE recon_type = 'BANK_TRANSFER' "
                + "AND base_key = ?", Integer.class, baseKey);
    }
}
