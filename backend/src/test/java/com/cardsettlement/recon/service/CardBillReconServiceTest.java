package com.cardsettlement.recon.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.zaxxer.hikari.HikariDataSource;

import com.cardsettlement.approval.service.ClaimApprovalService;
import com.cardsettlement.auth.security.JwtTokenProvider;
import com.cardsettlement.common.trace.TraceIdFilter;
import com.cardsettlement.closing.dto.ClosingStatusResponse;
import com.cardsettlement.closing.service.MonthlyClosingService;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.ledger.service.JournalReversalService;
import com.cardsettlement.recon.dto.ReconResultResponse;
import com.cardsettlement.support.ApprovalFixture;
import com.cardsettlement.support.ApprovalFixture.CardTx;
import com.cardsettlement.support.ApprovalFixture.SubmittedClaim;
import com.cardsettlement.support.FakeCardBillServer;
import com.cardsettlement.support.OracleTestSupport;

/**
 * 마감 배치를 끝까지 돌려 청구 대사와 확정·불일치 판정을 봄. 카드사는 네트워크 너머 모의 서버(FakeCardBillServer).
 * 테스트마다 다른 2022·2023년 달을 써서 서로의 거래·전표가 섞이지 않게 함.
 */
@AutoConfigureMockMvc
class CardBillReconServiceTest extends OracleTestSupport {

    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);
    private static final String CREATED_BY = "TEST-P6";
    private static final FakeCardBillServer CARD_COMPANY = FakeCardBillServer.start(ownerJdbc());

    private final ApprovalFixture fixture = new ApprovalFixture(OWNER_JDBC, CREATED_BY);

    @Autowired
    MonthlyClosingService closingService;

    @Autowired
    CardBillReconService reconService;

    @Autowired
    ClaimApprovalService approvalService;

    @Autowired
    JournalReversalService reversalService;

    @Autowired
    JobExplorer jobExplorer;

    @Autowired
    JdbcTemplate appJdbc;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    DataSource dataSource;

    @Autowired
    JwtTokenProvider jwtTokenProvider;

    private String financeBearer() {
        Long financeId = appJdbc.queryForObject("SELECT member_id FROM member WHERE login_id = 'finance.lee'", Long.class);
        return "Bearer " + jwtTokenProvider.createToken(financeId);
    }

    @DynamicPropertySource
    static void cardCompanyUrl(DynamicPropertyRegistry registry) {
        registry.add("external.card-base-url", CARD_COMPANY::baseUrl);
    }

    @BeforeEach
    void resetCardCompany() {
        CARD_COMPANY.reset();
    }

    @AfterAll
    static void deleteCreatedData() {
        try {
            String months = "SELECT closing_run_id FROM closing_run WHERE closing_month LIKE '2022%' OR closing_month LIKE '2023%'";
            OWNER_JDBC.update("DELETE FROM recon_result WHERE closing_run_id IN (" + months + ")");
            OWNER_JDBC.update("DELETE FROM card_bill WHERE closing_run_id IN (" + months + ")");
            OWNER_JDBC.update("DELETE FROM allocation_result WHERE closing_run_id IN (" + months + ")");
            OWNER_JDBC.update("DELETE FROM closing_run WHERE closing_run_id IN (" + months + ")");
            new ApprovalFixture(OWNER_JDBC, CREATED_BY).deleteCreatedData();
        } finally {
            OWNER_DATA_SOURCE.destroy();
        }
    }

    @Test
    @DisplayName("카드사 청구액과 미지급금 순액·건수가 같으면 CONFIRMED. 받은 청구 내역과 일치 행도 남는다")
    void confirmsWhenBillMatches() throws Exception {
        String month = "2023-01";
        LocalDateTime at = LocalDateTime.of(2023, 1, 10, 12, 0);
        approve(fixture.submittedClaim(new CardTx(at, 11000, 10000, 1000)));
        approve(fixture.submittedClaim(new CardTx(at, 5500, 5000, 500)));
        // 같은 달 승인 뒤 전액 취소: 반대 분개로 미지급금 순액·건수에서 빠지고, 카드사도 승인 − 취소로 청구
        SubmittedClaim canceled = fixture.submittedClaim(new CardTx(at, 3300, 3000, 300));
        approve(canceled);
        fixture.cancel(canceled.cardTransactionIds().get(0), at.plusDays(5));
        reversalService.reversePendingCancels("TEST");

        long runId = startAndWait(month);

        assertThat(runStatus(runId)).isEqualTo("CONFIRMED");
        assertThat(OWNER_JDBC.queryForObject("SELECT finished_at FROM closing_run WHERE closing_run_id = ?",
                LocalDateTime.class, runId)).isNotNull();
        assertThat(cardBills(runId)).containsExactly("C01 202301 16500 2");
        assertThat(reconRows(runId)).containsExactly("1 SUMMARY C01 16500 16500 0 2 2 Y null");
        ClosingStatusResponse status = closingService.status(month);
        assertThat(status.status()).isEqualTo("CONFIRMED");
        assertThat(status.cardBillRecon()).isEqualTo(new ClosingStatusResponse.CardBillRecon(1, 0));
    }

    @Test
    @DisplayName("[11장] 카드사 청구액을 틀리게 하면 불일치를 잡고 확정하지 않는다. 원인 거래는 건별 대사로 남는다")
    void mismatchWhenBillIsWrong() throws Exception {
        String month = "2023-03";
        LocalDateTime at = LocalDateTime.of(2023, 3, 10, 12, 0);
        SubmittedClaim wrong = fixture.submittedClaim(new CardTx(at, 11000, 10000, 1000));
        approve(wrong);
        approve(fixture.submittedClaim(new CardTx(at, 5500, 5000, 500)));
        String wrongApprovalNo = fixture.approvalNo(wrong.cardTransactionIds().get(0));
        CARD_COMPANY.wrongBill(wrongApprovalNo, 1000);

        long runId = startAndWait(month);

        assertThat(runStatus(runId)).isEqualTo("MISMATCH");
        assertThat(reconRows(runId)).containsExactly(
                "1 SUMMARY C01 16500 17500 1000 2 2 N AMOUNT_DIFF",
                "1 DETAIL C01 11000 12000 1000 null null N AMOUNT_DIFF");
        assertThat(OWNER_JDBC.queryForObject("SELECT approval_no FROM recon_result WHERE closing_run_id = ? "
                + "AND recon_level = 'DETAIL'", String.class, runId)).isEqualTo(wrongApprovalNo);
        assertThat(closingService.status(month).cardBillRecon()).isEqualTo(new ClosingStatusResponse.CardBillRecon(0, 1));

        mockMvc.perform(get("/api/reconciliations/card-bills").param("month", month)
                        .header("Authorization", financeBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reconType").value("CARD_BILL"))
                .andExpect(jsonPath("$.baseKey").value("2023-03"))
                .andExpect(jsonPath("$.runNo").value(1))
                .andExpect(jsonPath("$.matchCount").value(0))
                .andExpect(jsonPath("$.mismatchCount").value(1))
                .andExpect(jsonPath("$.items[0].level").value("SUMMARY"))
                .andExpect(jsonPath("$.items[0].cardCompanyName").isNotEmpty())
                .andExpect(jsonPath("$.items[0].differenceAmount").value(1000))
                .andExpect(jsonPath("$.items[0].matched").value(false))
                .andExpect(jsonPath("$.items[1].level").value("DETAIL"))
                .andExpect(jsonPath("$.items[1].approvalNo").value(wrongApprovalNo))
                .andExpect(jsonPath("$.items[1].transactionType").value("APPROVAL"))
                .andExpect(jsonPath("$.items[1].mismatchReason").value("AMOUNT_DIFF"));
    }

    @Test
    @DisplayName("불일치한 달은 열린 달이라 그 달 거래를 승인할 수 있고, 다시 마감하면 새 전표가 반영돼 확정된다")
    void mismatchMonthStaysOpenAndConfirmsOnRerun() throws Exception {
        String month = "2023-05";
        LocalDateTime at = LocalDateTime.of(2023, 5, 10, 12, 0);
        approve(fixture.submittedClaim(new CardTx(at, 11000, 10000, 1000)));
        // 카드사는 청구했지만 결재가 늦어 마감 때 전표가 없는 거래
        SubmittedClaim late = fixture.submittedClaim(new CardTx(at.plusDays(10), 2200, 2000, 200));

        long run1 = startAndWait(month);

        assertThat(runStatus(run1)).isEqualTo("MISMATCH");
        assertThat(reconRows(run1)).containsExactly(
                "1 SUMMARY C01 11000 13200 2200 1 2 N AMOUNT_DIFF",
                "1 DETAIL C01 null 2200 2200 null null N ONLY_EXTERNAL");

        approve(late);
        assertThat(OWNER_JDBC.queryForObject("SELECT accounting_month FROM journal_entry WHERE source_claim_id = ?",
                String.class, late.claimId())).isEqualTo("202305");

        long run2 = startAndWait(month);

        assertThat(runStatus(run2)).isEqualTo("CONFIRMED");
        assertThat(reconRows(run2)).containsExactly("2 SUMMARY C01 13200 13200 0 2 2 Y null");
        assertThat(OWNER_JDBC.queryForObject("SELECT COUNT(DISTINCT journal_entry_id) FROM allocation_result "
                + "WHERE closing_month = '202305'", Integer.class)).isEqualTo(2);
        // 회차를 주지 않으면 최근 회차, 주면 그 회차
        assertThat(reconService.result(month, null).runNo()).isEqualTo(2);
        ReconResultResponse first = reconService.result(month, 1);
        assertThat(first.mismatchCount()).isEqualTo(1);
        assertThat(first.items()).hasSize(2);
    }

    @Test
    @DisplayName("[11장] 확정된 달은 다시 마감할 수 없고, 그 달 거래의 승인·취소는 다음 열린 달 전표가 되며 앱 계정으로 전표를 고칠 수 없다")
    void confirmedMonthRejectsChanges() throws Exception {
        String month = "2023-07";
        LocalDateTime at = LocalDateTime.of(2023, 7, 10, 12, 0);
        SubmittedClaim approved = fixture.submittedClaim(new CardTx(at, 11000, 10000, 1000));
        approve(approved);
        long runId = startAndWait(month);
        assertThat(runStatus(runId)).isEqualTo("CONFIRMED");
        long confirmedEntry = entryIdOf(approved);

        assertThatThrownBy(() -> closingService.start(month, "TEST"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CLOSING_ALREADY_CONFIRMED));

        SubmittedClaim lateJuly = fixture.submittedClaim(new CardTx(at.plusDays(5), 2200, 2000, 200));
        approve(lateJuly);
        fixture.cancel(approved.cardTransactionIds().get(0), at.plusDays(15));
        reversalService.reversePendingCancels("TEST");

        assertThat(OWNER_JDBC.queryForList("SELECT entry_type || ' ' || accounting_month FROM journal_entry "
                + "WHERE source_claim_id IN (?, ?) ORDER BY journal_entry_id", String.class,
                approved.claimId(), lateJuly.claimId()))
                .containsExactly("NORMAL 202307", "NORMAL 202308", "REVERSAL 202308");
        assertThatThrownBy(() -> appJdbc.update("UPDATE journal_line SET amount = amount + 1 WHERE journal_entry_id = ?",
                confirmedEntry))
                .hasMessageContaining("missing UPDATE privilege");
        assertThatThrownBy(() -> appJdbc.update("UPDATE allocation_result SET allocated_amount = 0 "
                + "WHERE journal_entry_id = ?", confirmedEntry))
                .hasMessageContaining("missing UPDATE privilege");
        assertThat(OWNER_JDBC.queryForObject("SELECT SUM(amount) FROM journal_line WHERE journal_entry_id = ?",
                Long.class, confirmedEntry)).isEqualTo(22000L);
    }

    @Test
    @DisplayName("카드사 청구 내역을 받지 못하면 확정하지 않고 CLOSING으로 남고, 재시작하면 끝난 배부는 건너뛰고 대사부터 이어서 확정한다")
    void staysClosingWhenBillFetchFailsAndResumesFromRecon() throws Exception {
        String month = "2023-09";
        approve(fixture.submittedClaim(new CardTx(LocalDateTime.of(2023, 9, 10, 12, 0), 11000, 10000, 1000)));
        CARD_COMPANY.failBills(500);

        long runId = closingService.start(month, "TEST").latestRun().closingRunId();

        assertThat(awaitJob(runId)).isEqualTo(BatchStatus.FAILED);
        assertThat(runStatus(runId)).isEqualTo("CLOSING");
        assertThat(cardBills(runId)).isEmpty();
        assertThat(reconRows(runId)).isEmpty();
        assertThat(OWNER_JDBC.queryForObject("SELECT COUNT(*) FROM allocation_result WHERE closing_run_id = ?",
                Integer.class, runId)).isEqualTo(1);

        CARD_COMPANY.reset();
        closingService.resume(runId);

        assertThat(awaitJob(runId)).isEqualTo(BatchStatus.COMPLETED);
        assertThat(runStatus(runId)).isEqualTo("CONFIRMED");
        assertThat(stepsOfLastExecution(runId)).containsExactly("cardBillReconStep");
        assertThat(OWNER_JDBC.queryForObject("SELECT COUNT(*) FROM allocation_result WHERE closing_run_id = ?",
                Integer.class, runId)).isEqualTo(1);
    }

    @Test
    @DisplayName("재시작할 때 이 실행에서 이미 받아 둔 청구 내역이 있으면 카드사를 다시 부르지 않고 그 값으로 대사한다")
    void usesSavedBillOnRestart() throws Exception {
        String month = "2023-11";
        approve(fixture.submittedClaim(new CardTx(LocalDateTime.of(2023, 11, 10, 12, 0), 11000, 10000, 1000)));
        CARD_COMPANY.failBills(500);
        long runId = closingService.start(month, "TEST").latestRun().closingRunId();
        assertThat(awaitJob(runId)).isEqualTo(BatchStatus.FAILED);
        // 청구 내역을 저장한 직후 서버가 죽은 상황. 저장된 행을 스키마 계정으로 넣어 대신함
        OWNER_JDBC.update("INSERT INTO card_bill (card_bill_id, closing_run_id, card_company_code, billing_month, "
                + "bill_total_amount, bill_count, received_at, created_by) VALUES (seq_card_bill.NEXTVAL, ?, 'C01', "
                + "'202311', 11000, 1, SYSTIMESTAMP, 'BATCH')", runId);
        CARD_COMPANY.reset();

        closingService.resume(runId);

        assertThat(awaitJob(runId)).isEqualTo(BatchStatus.COMPLETED);
        assertThat(CARD_COMPANY.billRequestCount()).isZero();
        assertThat(runStatus(runId)).isEqualTo("CONFIRMED");
        assertThat(cardBills(runId)).containsExactly("C01 202311 11000 1");
    }

    @Test
    @DisplayName("청구 명세 조회가 실패해도 총액 불일치 판정(MISMATCH)은 그대로이고 원인 거래 행만 남지 않는다")
    void mismatchStaysWhenDetailFetchFails() throws Exception {
        String month = "2022-01";
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(LocalDateTime.of(2022, 1, 10, 12, 0), 11000, 10000, 1000));
        approve(claim);
        CARD_COMPANY.wrongBill(fixture.approvalNo(claim.cardTransactionIds().get(0)), -500);
        CARD_COMPANY.failDetails(500);

        long runId = startAndWait(month);

        assertThat(runStatus(runId)).isEqualTo("MISMATCH");
        assertThat(reconRows(runId)).containsExactly("1 SUMMARY C01 11000 10500 -500 1 1 N AMOUNT_DIFF");
    }

    @Test
    @DisplayName("[확정 직전 검증] 배부가 끝난 뒤 귀속월 전표가 끼어들면(마감 시작 락이 깨진 경우) 청구액이 맞아도 확정하지 않는다")
    void unallocatedEntryBlocksConfirm() throws Exception {
        String month = "2022-03";
        approve(fixture.submittedClaim(new CardTx(LocalDateTime.of(2022, 3, 10, 12, 0), 11000, 10000, 1000)));
        // 다른 달 거래의 결의. 이 결의 전표가 3월 귀속으로 끼어든 상황을 만듦(3월 청구액은 그대로)
        SubmittedClaim intruder = fixture.submittedClaim(new CardTx(LocalDateTime.of(2022, 2, 10, 12, 0), 1100, 1000, 100));
        CARD_COMPANY.holdBills();

        long runId = closingService.start(month, "TEST").latestRun().closingRunId();
        assertThat(CARD_COMPANY.awaitBillsRequest()).isTrue();
        // 배부 Step이 끝나고 대사가 청구 내역을 받는 중. 앱 코드의 락을 거치지 않고 전표를 넣음
        OWNER_JDBC.update("INSERT INTO journal_entry (journal_entry_id, entry_no, entry_type, entry_date, accounting_month, "
                + "source_claim_id, description, created_by) VALUES (seq_journal_entry.NEXTVAL, "
                + "'JEX' || seq_journal_entry.CURRVAL, 'NORMAL', DATE '2022-04-01', '202203', ?, '락 우회', ?)",
                intruder.claimId(), CREATED_BY);
        CARD_COMPANY.release();

        assertThat(awaitJob(runId)).isEqualTo(BatchStatus.COMPLETED);
        assertThat(runStatus(runId)).isEqualTo("MISMATCH");
        // 청구 대사 자체는 일치
        assertThat(reconRows(runId)).containsExactly("1 SUMMARY C01 11000 11000 0 1 1 Y null");
    }

    @Test
    @DisplayName("카드사가 한 거래를 두 번 청구하면 불일치로 끝나고, 그 거래가 건별 대사에 두 배 금액으로 남는다")
    void doubleBilledTransactionIsDetailed() throws Exception {
        String month = "2022-05";
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(LocalDateTime.of(2022, 5, 10, 12, 0), 11000, 10000, 1000));
        approve(claim);
        CARD_COMPANY.doubleBill(fixture.approvalNo(claim.cardTransactionIds().get(0)));

        long runId = startAndWait(month);

        assertThat(runStatus(runId)).isEqualTo("MISMATCH");
        assertThat(reconRows(runId)).containsExactly(
                "1 SUMMARY C01 11000 22000 11000 1 2 N AMOUNT_DIFF",
                "1 DETAIL C01 11000 22000 11000 null null N AMOUNT_DIFF");
    }

    @Test
    @DisplayName("청구 명세의 전체 건수와 받은 건수가 다르면 일부만 비교하지 않고 건별 대사를 생략한다. 총액 불일치 판정은 그대로")
    void detailSkippedWhenTotalCountDiffers() throws Exception {
        String month = "2022-07";
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(LocalDateTime.of(2022, 7, 10, 12, 0), 11000, 10000, 1000));
        approve(claim);
        CARD_COMPANY.wrongBill(fixture.approvalNo(claim.cardTransactionIds().get(0)), 1000);
        // 실제 1건인데 1501건이라고 응답 → 2쪽까지만 요청하고 끝남
        CARD_COMPANY.detailTotalCountOffset(1500);

        long runId = startAndWait(month);

        assertThat(runStatus(runId)).isEqualTo("MISMATCH");
        assertThat(reconRows(runId)).containsExactly("1 SUMMARY C01 11000 12000 1000 1 1 N AMOUNT_DIFF");
        assertThat(CARD_COMPANY.detailRequestCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("청구 명세 전체 건수가 페이지 상한을 넘으면 더 요청하지 않고 건별 대사를 생략한다")
    void detailSkippedWhenPagesExceedLimit() throws Exception {
        String month = "2022-09";
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(LocalDateTime.of(2022, 9, 10, 12, 0), 11000, 10000, 1000));
        approve(claim);
        CARD_COMPANY.wrongBill(fixture.approvalNo(claim.cardTransactionIds().get(0)), 1000);
        CARD_COMPANY.detailTotalCountOffset(5_000_000);

        long runId = startAndWait(month);

        assertThat(runStatus(runId)).isEqualTo("MISMATCH");
        assertThat(reconRows(runId)).containsExactly("1 SUMMARY C01 11000 12000 1000 1 1 N AMOUNT_DIFF");
        assertThat(CARD_COMPANY.detailRequestCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("[수신 전문 검증] 다른 달 청구 내역이 오면 저장·확정하지 않고 CLOSING으로 남고, 바른 응답으로 재시작하면 확정한다")
    void rejectsBillOfOtherMonth() throws Exception {
        String month = "2022-08";
        approve(fixture.submittedClaim(new CardTx(LocalDateTime.of(2022, 8, 10, 12, 0), 11000, 10000, 1000)));
        CARD_COMPANY.billsBody(Map.of("month", "2022-07",
                "items", List.of(Map.of("cardCompanyCode", "C01", "billTotalAmount", 11000, "billCount", 1))));

        long runId = closingService.start(month, "TEST").latestRun().closingRunId();

        assertThat(awaitJob(runId)).isEqualTo(BatchStatus.FAILED);
        assertThat(runStatus(runId)).isEqualTo("CLOSING");
        assertThat(cardBills(runId)).isEmpty();
        assertThat(reconRows(runId)).isEmpty();
        assertThat(lastExecution(runId).getStepExecutions()).filteredOn(s -> s.getStepName().equals("cardBillReconStep"))
                .singleElement()
                .satisfies(s -> assertThat(s.getExitStatus().getExitDescription())
                        .contains("카드사 청구 내역 거부 마감월=2022-08"));

        CARD_COMPANY.reset();
        closingService.resume(runId);

        assertThat(awaitJob(runId)).isEqualTo(BatchStatus.COMPLETED);
        assertThat(runStatus(runId)).isEqualTo("CONFIRMED");
        assertThat(cardBills(runId)).containsExactly("C01 202208 11000 1");
    }

    @Test
    @DisplayName("마감 요청 API의 traceId가 배치 스레드로 이어져 카드사 청구 내역·명세 호출 헤더에 같은 값으로 실린다")
    void traceIdFollowsClosingRequestToCardCompany() throws Exception {
        String month = "2022-10";
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(LocalDateTime.of(2022, 10, 10, 12, 0), 11000, 10000, 1000));
        approve(claim);
        CARD_COMPANY.wrongBill(fixture.approvalNo(claim.cardTransactionIds().get(0)), 1000);

        String traceId = mockMvc.perform(post("/api/closings/{month}/runs", month)
                        .header("Authorization", financeBearer()))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getHeader(TraceIdFilter.HEADER);
        long runId = OWNER_JDBC.queryForObject("SELECT MAX(closing_run_id) FROM closing_run WHERE closing_month = '202210'",
                Long.class);

        assertThat(awaitJob(runId)).isEqualTo(BatchStatus.COMPLETED);
        assertThat(traceId).isNotBlank();
        assertThat(CARD_COMPANY.receivedTraceIds()).containsExactly("/bills " + traceId, "/bills/details " + traceId);
    }

    @Test
    @DisplayName("카드사 청구 내역을 기다리는 동안 배치가 DB 커넥션을 쥐고 있지 않다")
    void releasesConnectionWhileWaitingForCardCompany() throws Exception {
        String month = "2022-11";
        approve(fixture.submittedClaim(new CardTx(LocalDateTime.of(2022, 11, 10, 12, 0), 11000, 10000, 1000)));
        CARD_COMPANY.holdBills();

        long runId = closingService.start(month, "TEST").latestRun().closingRunId();
        assertThat(CARD_COMPANY.awaitBillsRequest()).isTrue();
        int activeWhileWaiting = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean().getActiveConnections();
        CARD_COMPANY.release();

        assertThat(awaitJob(runId)).isEqualTo(BatchStatus.COMPLETED);
        assertThat(activeWhileWaiting).isZero();
        assertThat(runStatus(runId)).isEqualTo("CONFIRMED");
    }

    @Test
    @DisplayName("대사 결과 조회: 대사하지 않은 달은 404 RECON_RESULT_NOT_FOUND, 마감월 형식이 틀리면 400")
    void reconResultNotFoundAndBadMonth() throws Exception {
        mockMvc.perform(get("/api/reconciliations/card-bills").param("month", "2022-12")
                        .header("Authorization", financeBearer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RECON_RESULT_NOT_FOUND"));
        mockMvc.perform(get("/api/reconciliations/card-bills").param("month", "202212")
                        .header("Authorization", financeBearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("month"));
    }

    private long startAndWait(String month) throws InterruptedException {
        long runId = closingService.start(month, "TEST").latestRun().closingRunId();
        assertThat(awaitJob(runId)).isEqualTo(BatchStatus.COMPLETED);
        return runId;
    }

    private BatchStatus awaitJob(long runId) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (System.nanoTime() < deadline) {
            JobExecution execution = lastExecution(runId);
            if (execution != null && !execution.isRunning()) {
                return execution.getStatus();
            }
            Thread.sleep(100);
        }
        throw new AssertionError("마감 배치가 60초 안에 끝나지 않음 closingRunId=" + runId);
    }

    private JobExecution lastExecution(long runId) {
        Long jobExecutionId = OWNER_JDBC.queryForObject(
                "SELECT job_execution_id FROM closing_run WHERE closing_run_id = ?", Long.class, runId);
        return jobExecutionId == null ? null : jobExplorer.getJobExecution(jobExecutionId);
    }

    private List<String> stepsOfLastExecution(long runId) {
        return lastExecution(runId).getStepExecutions().stream().map(StepExecution::getStepName).toList();
    }

    private void approve(SubmittedClaim claim) {
        approvalService.approve(claim.claimId(), claim.approverId(), claim.approverLoginId());
    }

    private long entryIdOf(SubmittedClaim claim) {
        return OWNER_JDBC.queryForObject("SELECT journal_entry_id FROM journal_entry WHERE source_claim_id = ? "
                + "AND entry_type = 'NORMAL'", Long.class, claim.claimId());
    }

    private String runStatus(long runId) {
        return OWNER_JDBC.queryForObject("SELECT run_status FROM closing_run WHERE closing_run_id = ?",
                String.class, runId);
    }

    private List<String> cardBills(long runId) {
        return OWNER_JDBC.queryForList("SELECT card_company_code || ' ' || billing_month || ' ' || bill_total_amount "
                + "|| ' ' || bill_count FROM card_bill WHERE closing_run_id = ? ORDER BY card_company_code",
                String.class, runId);
    }

    // 회차 단계 카드사 우리금액 외부금액 차이 우리건수 외부건수 일치 사유
    private List<String> reconRows(long runId) {
        return OWNER_JDBC.query("SELECT run_no, recon_level, card_company_code, expected_amount, actual_amount, "
                        + "difference_amount, expected_count, actual_count, match_yn, mismatch_reason FROM recon_result "
                        + "WHERE closing_run_id = ? ORDER BY CASE recon_level WHEN 'SUMMARY' THEN 0 ELSE 1 END, approval_no",
                (rs, i) -> {
                    StringBuilder row = new StringBuilder();
                    for (int c = 1; c <= 10; c++) {
                        row.append(c == 1 ? "" : " ").append(rs.getString(c));
                    }
                    return row.toString();
                }, runId);
    }
}
