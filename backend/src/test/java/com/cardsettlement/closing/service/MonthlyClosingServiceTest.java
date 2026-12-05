package com.cardsettlement.closing.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import com.cardsettlement.approval.service.ClaimApprovalService;
import com.cardsettlement.closing.dto.ClosingStatusResponse;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.ledger.domain.PendingCancel;
import com.cardsettlement.ledger.dto.ReversalResult;
import com.cardsettlement.ledger.mapper.JournalEntryMapper;
import com.cardsettlement.ledger.service.JournalEntryService;
import com.cardsettlement.ledger.service.JournalReversalService;
import com.cardsettlement.support.ApprovalFixture;
import com.cardsettlement.support.ApprovalFixture.CardTx;
import com.cardsettlement.support.ApprovalFixture.SubmittedClaim;
import com.cardsettlement.support.FakeCardBillServer;
import com.cardsettlement.support.OracleTestSupport;

/**
 * 마감 배치를 실제 Oracle에서 비동기로 돌리고 끝날 때까지 기다려 결과를 봄. 청크 크기 2(OracleTestSupport).
 * 테스트마다 다른 2024년 달을 써서 서로의 전표가 섞이지 않게 함. 배부 뒤 청구 대사는 모의 카드사(HTTP)를 부름.
 */
class MonthlyClosingServiceTest extends OracleTestSupport {

    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);

    private static final String CREATED_BY = "TEST-P5";
    private static final FakeCardBillServer CARD_COMPANY = FakeCardBillServer.start(ownerJdbc());

    private final ApprovalFixture fixture = new ApprovalFixture(OWNER_JDBC, CREATED_BY);

    @Autowired
    MonthlyClosingService closingService;

    @Autowired
    ClaimApprovalService approvalService;

    @Autowired
    JournalEntryService journalEntryService;

    @Autowired
    JournalReversalService reversalService;

    @Autowired
    JournalEntryMapper journalEntryMapper;

    @Autowired
    JobExplorer jobExplorer;

    @Autowired
    TransactionTemplate transactionTemplate;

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
            OWNER_JDBC.update("DELETE FROM recon_result WHERE recon_type = 'CARD_BILL' AND base_key LIKE '2024%'");
            OWNER_JDBC.update("DELETE FROM card_bill WHERE billing_month LIKE '2024%'");
            OWNER_JDBC.update("DELETE FROM allocation_result WHERE closing_month LIKE '2024%'");
            OWNER_JDBC.update("DELETE FROM closing_run WHERE closing_month LIKE '2024%'");
            new ApprovalFixture(OWNER_JDBC, CREATED_BY).deleteCreatedData();
        } finally {
            OWNER_DATA_SOURCE.destroy();
        }
    }

    @Test
    @DisplayName("같은 달을 두 번 마감해도 배부 결과와 합계가 같다(두 번째는 이미 있는 배부를 건너뜀)")
    void sameResultWhenRunTwice() throws Exception {
        String month = "2024-01";
        List<SubmittedClaim> claims = approvedEntries(LocalDateTime.of(2024, 1, 10, 12, 0));

        // 1회차는 카드사 청구액이 틀려 불일치, 카드사가 고친 뒤 2회차
        CARD_COMPANY.wrongBill(fixture.approvalNo(claims.get(0).cardTransactionIds().get(0)), 1000);
        long run1 = startAndWait(month);
        assertThat(runStatus(run1)).isEqualTo("MISMATCH");
        List<String> first = allocations("202401");
        CARD_COMPANY.reset();
        long run2 = startAndWait(month);

        assertThat(allocations("202401")).isEqualTo(first).hasSize(6);
        assertThat(run(run2)).containsEntry("PROCESSED_COUNT", 3).containsEntry("TARGET_COUNT", 3)
                .containsEntry("ALLOCATED_TOTAL_AMOUNT", 18334L);
        assertThat(run(run2).get("ALLOCATED_TOTAL_AMOUNT")).isEqualTo(run(run1).get("ALLOCATED_TOTAL_AMOUNT"));
        assertThat(allocatedSum("202401")).isEqualTo(18334L);
        // 배부 행은 처음 넣은 실행을 가리킴
        assertThat(OWNER_JDBC.queryForList("SELECT DISTINCT closing_run_id FROM allocation_result "
                + "WHERE closing_month = '202401'", Long.class)).containsExactly(run1);

        ClosingStatusResponse status = closingService.status(month);
        assertThat(status.status()).isEqualTo("CONFIRMED");
        assertThat(status.latestRun().runNo()).isEqualTo(2);
        assertThat(status.runs()).extracting(ClosingStatusResponse.PreviousRun::runNo,
                ClosingStatusResponse.PreviousRun::status).containsExactly(tuple(1, "MISMATCH"));
    }

    @Test
    @DisplayName("[보호 장치 제거] 배부 결과 UNIQUE를 빼면 두 번째 마감이 같은 배부를 또 넣어 금액이 2배가 된다")
    void doubledWithoutUniqueKey() throws Exception {
        String month = "2024-02";
        List<SubmittedClaim> claims = approvedEntries(LocalDateTime.of(2024, 2, 10, 12, 0));
        OWNER_JDBC.execute("ALTER TABLE allocation_result DROP CONSTRAINT uk_allocation_result");
        try {
            CARD_COMPANY.wrongBill(fixture.approvalNo(claims.get(0).cardTransactionIds().get(0)), 1000);
            startAndWait(month);
            CARD_COMPANY.reset();
            startAndWait(month);

            assertThat(allocatedSum("202402")).isEqualTo(18334L * 2);
        } finally {
            OWNER_JDBC.update("DELETE FROM allocation_result WHERE closing_month = '202402'");
            OWNER_JDBC.execute("ALTER TABLE allocation_result ADD CONSTRAINT uk_allocation_result "
                    + "UNIQUE (closing_month, journal_entry_id, department_code)");
        }
    }

    @Test
    @DisplayName("처리 도중 멈춘 마감을 다시 돌리면 커밋된 청크 다음 전표부터 이어서 처리하고 결과는 한 번 돌린 것과 같다")
    void resumesFromLastCommittedChunk() throws Exception {
        String month = "2024-03";
        List<SubmittedClaim> claims = fiveApprovedClaims(LocalDateTime.of(2024, 3, 5, 9, 0));
        Map<String, Integer> ratiosOfThird = removeRatios(claims.get(2));

        long runId = startAndWait(month);
        // 청크 크기 2: 첫 청크(전표 1·2)만 커밋되고 세 번째 전표에서 멈춤
        assertThat(run(runId)).containsEntry("PROCESSED_COUNT", 2).containsEntry("ALLOCATED_TOTAL_AMOUNT", 3000L);
        assertThat(run(runId).get("LAST_PROCESSED_ENTRY_ID")).isEqualTo(entryIdOf(claims.get(1)));
        assertThat(allocations("202403")).hasSize(2);

        fixture.allocate(claims.get(2).claimId(), ratiosOfThird);
        // 서버가 죽은 것처럼 배치 실행을 STARTED로 되돌림. 기동 때 재시작(resumeStoppedRuns)과 같은 경로
        markJobKilled(runId);
        closingService.resume(runId);
        awaitJob(runId);

        assertThat(run(runId)).containsEntry("PROCESSED_COUNT", 5).containsEntry("TARGET_COUNT", 5)
                .containsEntry("ALLOCATED_TOTAL_AMOUNT", 15000L);
        assertThat(allocatedSum("202403")).isEqualTo(15000L);
        assertThat(allocations("202403")).hasSize(5);
        assertThat(lastAllocationStep(runId).getReadCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("[보호 장치 제거] 처리 위치 기록이 없으면 재시작이 처음부터 읽어 앞 청크를 다시 처리한다")
    void reprocessesWithoutPosition() throws Exception {
        String month = "2024-04";
        List<SubmittedClaim> claims = fiveApprovedClaims(LocalDateTime.of(2024, 4, 5, 9, 0));
        Map<String, Integer> ratiosOfThird = removeRatios(claims.get(2));
        long runId = startAndWait(month);
        fixture.allocate(claims.get(2).claimId(), ratiosOfThird);

        OWNER_JDBC.update("UPDATE closing_run SET last_processed_entry_id = NULL WHERE closing_run_id = ?", runId);
        closingService.resume(runId);
        awaitJob(runId);

        // 전표 1·2가 두 번 처리됨. 배부 행은 UNIQUE로 막혀도 실행의 건수·합계가 틀어짐
        assertThat(run(runId)).containsEntry("PROCESSED_COUNT", 7).containsEntry("ALLOCATED_TOTAL_AMOUNT", 18000L);
        assertThat(lastAllocationStep(runId).getReadCount()).isEqualTo(5);
    }

    @Test
    @DisplayName("끝전은 비율이 가장 큰 부서에 가고, 반대 분개는 음수로 배부되어 취소된 결의의 부서별 합계가 0이 된다")
    void remainderAndReversal() throws Exception {
        String month = "2024-05";
        LocalDateTime at = LocalDateTime.of(2024, 5, 10, 12, 0);
        String d1 = fixture.newDepartment();
        String d2 = fixture.newDepartment();
        String d3 = fixture.newDepartment();
        SubmittedClaim seventyThirty = fixture.submittedClaim(new CardTx(at, 11001, 10001, 1000));
        fixture.allocate(seventyThirty.claimId(), ordered(d1, 70, d2, 30));
        SubmittedClaim threeWay = fixture.submittedClaim(new CardTx(at, 11002, 10002, 1000));
        fixture.allocate(threeWay.claimId(), ordered(d1, 33, d2, 33, d3, 34));
        approve(seventyThirty);
        approve(threeWay);
        fixture.cancel(seventyThirty.cardTransactionIds().get(0), at.plusDays(3));
        reversalService.reversePendingCancels("TEST");

        long runId = startAndWait(month);

        long original = entryIdOf(seventyThirty);
        long reversal = OWNER_JDBC.queryForObject("SELECT journal_entry_id FROM journal_entry WHERE original_entry_id = ?",
                Long.class, original);
        assertThat(allocationsOf(original)).containsExactly(d1 + " 70 10001 7001 Y", d2 + " 30 10001 3000 N");
        assertThat(allocationsOf(reversal)).containsExactly(d1 + " 70 -10001 -7001 Y", d2 + " 30 -10001 -3000 N");
        assertThat(allocationsOf(entryIdOf(threeWay)))
                .containsExactly(d1 + " 33 10002 3300 N", d2 + " 33 10002 3300 N", d3 + " 34 10002 3402 Y");
        assertThat(run(runId)).containsEntry("TARGET_COUNT", 3).containsEntry("ALLOCATED_TOTAL_AMOUNT", 10002L);
        assertThat(OWNER_JDBC.queryForList("SELECT department_code || ' ' || SUM(allocated_amount) FROM allocation_result "
                + "WHERE closing_month = '202405' GROUP BY department_code ORDER BY department_code", String.class))
                .containsExactly(d1 + " 3300", d2 + " 3300", d3 + " 3402");
    }

    @Test
    @DisplayName("승인이 전표를 넣고 커밋하기 전에 마감을 시작하면 마감은 커밋까지 기다렸다가 그 전표를 포함하고, 그 뒤 승인은 409")
    void closingStartWaitsForApprovalInProgress() throws Exception {
        String month = "2024-06";
        LocalDateTime at = LocalDateTime.of(2024, 6, 10, 12, 0);
        approve(fixture.submittedClaim(new CardTx(at, 1100, 1000, 100)));
        SubmittedClaim inFlight = fixture.submittedClaim(new CardTx(at, 2200, 2000, 200));
        SubmittedClaim afterStart = fixture.submittedClaim(new CardTx(at, 3300, 3000, 300));
        // 청구 내역을 못 받게 해 배부 뒤에도 CLOSING으로 남김(마감 중 승인 409 확인용)
        CARD_COMPANY.failBills(500);

        long runId = startWhileEntryInFlight(month, () -> approve(inFlight));

        assertThat(run(runId)).containsEntry("TARGET_COUNT", 2).containsEntry("ALLOCATED_TOTAL_AMOUNT", 3000L);
        assertThat(allocationsOf(entryIdOf(inFlight))).hasSize(1);
        assertThatThrownBy(() -> approve(afterStart))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CLOSING_IN_PROGRESS));
    }

    @Test
    @DisplayName("반대 분개가 커밋하기 전에 마감을 시작하면 마감은 기다렸다가 반대 분개를 포함하고, 그 뒤 취소는 다음 주기로 미룸")
    void closingStartWaitsForReversalInProgress() throws Exception {
        String month = "2024-07";
        LocalDateTime at = LocalDateTime.of(2024, 7, 10, 12, 0);
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(at, 1100, 1000, 100), new CardTx(at, 2200, 2000, 200));
        approve(claim);
        long cancel1 = fixture.cancel(claim.cardTransactionIds().get(0), at.plusDays(1));
        PendingCancel pending = journalEntryMapper.selectPendingCancels().stream()
                .filter(c -> c.cancelTransactionId() == cancel1).findFirst().orElseThrow();
        CARD_COMPANY.failBills(500);

        long runId = startWhileEntryInFlight(month, () -> journalEntryService.createReversal(pending, "TEST"));

        assertThat(run(runId)).containsEntry("TARGET_COUNT", 2).containsEntry("ALLOCATED_TOTAL_AMOUNT", 2000L);
        long cancel2 = fixture.cancel(claim.cardTransactionIds().get(1), at.plusDays(2));
        ReversalResult result = reversalService.reversePendingCancels("TEST");
        assertThat(result.waitingForClosingCount()).isGreaterThanOrEqualTo(1);
        assertThat(OWNER_JDBC.queryForObject("SELECT COUNT(*) FROM journal_entry WHERE reversal_card_transaction_id = ?",
                Integer.class, cancel2)).isZero();
    }

    @Test
    @DisplayName("같은 달 마감을 동시에 5번 시작해도 실행은 1건이고 나머지는 409")
    void onlyOneRunWhenStartedConcurrently() throws Exception {
        String month = "2024-08";
        approvedEntries(LocalDateTime.of(2024, 8, 10, 12, 0));
        int threads = 5;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                go.await();
                return closingService.start(month, "TEST");
            }));
        }
        go.countDown();
        int started = 0;
        int conflicted = 0;
        for (Future<?> future : futures) {
            try {
                future.get(30, TimeUnit.SECONDS);
                started++;
            } catch (ExecutionException e) {
                assertThat(e.getCause()).isInstanceOfSatisfying(BusinessException.class,
                        b -> assertThat(b.getErrorCode()).isEqualTo(ErrorCode.CLOSING_IN_PROGRESS));
                conflicted++;
            }
        }
        pool.shutdown();

        assertThat(started).isEqualTo(1);
        assertThat(conflicted).isEqualTo(threads - 1);
        List<Long> runs = OWNER_JDBC.queryForList("SELECT closing_run_id FROM closing_run WHERE closing_month = '202408'",
                Long.class);
        assertThat(runs).hasSize(1);
        awaitJob(runs.get(0));
    }

    @Test
    @DisplayName("끝나지 않은 달은 400, 확정된 달은 409, 실행이 없는 달은 OPEN")
    void rejectsUnfinishedOrConfirmedMonth() {
        assertThatThrownBy(() -> closingService.start("2026-12", "TEST"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_CLOSING_MONTH));

        OWNER_JDBC.update("INSERT INTO closing_run (closing_run_id, closing_month, run_no, run_status, started_at, "
                + "created_by, updated_by) VALUES (seq_closing_run.NEXTVAL, '202409', 1, 'CONFIRMED', SYSTIMESTAMP, ?, ?)",
                CREATED_BY, CREATED_BY);
        assertThatThrownBy(() -> closingService.start("2024-09", "TEST"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CLOSING_ALREADY_CONFIRMED));

        ClosingStatusResponse open = closingService.status("2024-10");
        assertThat(open.status()).isEqualTo("OPEN");
        assertThat(open.latestRun()).isNull();
    }

    @Test
    @DisplayName("배부 비율 합이 100이 아닌 결의에서 배치가 멈추면 앞 청크만 남고 마감은 CLOSING, 비율을 고쳐 재시작하면 멈춘 전표부터 이어서 끝낸다")
    void stopsOnBadRatioSumAndResumesAfterFix() throws Exception {
        String month = "2024-11";
        List<SubmittedClaim> claims = approvedClaims(LocalDateTime.of(2024, 11, 5, 9, 0), 3);
        SubmittedClaim bad = claims.get(2);
        Map<String, Integer> original = removeRatios(bad);
        fixture.allocate(bad.claimId(), ordered(fixture.newDepartment(), 60, fixture.newDepartment(), 30));

        long runId = closingService.start(month, "TEST").latestRun().closingRunId();

        assertThat(awaitJob(runId)).isEqualTo(BatchStatus.FAILED);
        assertThat(lastAllocationStep(runId).getExitStatus().getExitDescription()).contains("배부 비율 합계가 100이 아님");
        assertThat(runStatus(runId)).isEqualTo("CLOSING");
        // 청크 크기 2: 전표 1·2 청크는 커밋, 세 번째 전표 청크는 배부·처리 위치 모두 롤백
        assertThat(run(runId)).containsEntry("PROCESSED_COUNT", 2).containsEntry("ALLOCATED_TOTAL_AMOUNT", 3000L);
        assertThat(run(runId).get("LAST_PROCESSED_ENTRY_ID")).isEqualTo(entryIdOf(claims.get(1)));
        assertThat(allocationsOf(entryIdOf(bad))).isEmpty();
        assertThat(allocatedSum("202411")).isEqualTo(3000L);
        assertThatThrownBy(() -> closingService.start(month, "TEST"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CLOSING_IN_PROGRESS));

        fixture.allocate(bad.claimId(), original);
        closingService.resume(runId);

        assertThat(awaitJob(runId)).isEqualTo(BatchStatus.COMPLETED);
        assertThat(lastAllocationStep(runId).getReadCount()).isEqualTo(1);
        assertThat(run(runId)).containsEntry("PROCESSED_COUNT", 3).containsEntry("TARGET_COUNT", 3)
                .containsEntry("ALLOCATED_TOTAL_AMOUNT", 6000L);
        assertThat(allocatedSum("202411")).isEqualTo(6000L);
        assertThat(allocationsOf(entryIdOf(bad))).isNotEmpty();
        assertThat(runStatus(runId)).isEqualTo("CONFIRMED");
    }

    @Test
    @DisplayName("배부 비율이 없는 결의가 있으면 배치가 멈추고 배부는 남지 않으며 마감은 CLOSING으로 남는다")
    void stopsOnMissingRatios() throws Exception {
        String month = "2024-12";
        SubmittedClaim claim = approvedClaims(LocalDateTime.of(2024, 12, 5, 9, 0), 1).get(0);
        removeRatios(claim);

        long runId = closingService.start(month, "TEST").latestRun().closingRunId();

        assertThat(awaitJob(runId)).isEqualTo(BatchStatus.FAILED);
        assertThat(lastAllocationStep(runId).getExitStatus().getExitDescription()).contains("배부 비율 없음");
        assertThat(runStatus(runId)).isEqualTo("CLOSING");
        assertThat(run(runId)).containsEntry("PROCESSED_COUNT", 0).containsEntry("TARGET_COUNT", 1);
        assertThat(allocations("202412")).isEmpty();
    }

    // 공급가 10001(70·30), 5000(100), 3333(33·33·34) → 비용 합계 18334
    private List<SubmittedClaim> approvedEntries(LocalDateTime at) {
        String d1 = fixture.newDepartment();
        String d2 = fixture.newDepartment();
        String d3 = fixture.newDepartment();
        SubmittedClaim a = fixture.submittedClaim(new CardTx(at, 11001, 10001, 1000));
        fixture.allocate(a.claimId(), ordered(d1, 70, d2, 30));
        SubmittedClaim b = fixture.submittedClaim(new CardTx(at, 5000, 5000, 0));
        SubmittedClaim c = fixture.submittedClaim(new CardTx(at, 3666, 3333, 333));
        fixture.allocate(c.claimId(), ordered(d1, 33, d2, 33, d3, 34));
        approve(a);
        approve(b);
        approve(c);
        return List.of(a, b, c);
    }

    // 공급가 1000~5000 → 비용 합계 15000. 전표 ID는 승인 순서대로 커짐
    private List<SubmittedClaim> fiveApprovedClaims(LocalDateTime at) {
        return approvedClaims(at, 5);
    }

    // i번째 결의 공급가 i*1000
    private List<SubmittedClaim> approvedClaims(LocalDateTime at, int count) {
        List<SubmittedClaim> claims = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            SubmittedClaim claim = fixture.submittedClaim(new CardTx(at, i * 1100L, i * 1000L, i * 100L));
            approve(claim);
            claims.add(claim);
        }
        return claims;
    }

    private Map<String, Integer> removeRatios(SubmittedClaim claim) {
        Map<String, Integer> ratios = new LinkedHashMap<>();
        OWNER_JDBC.query("SELECT department_code, allocation_rate FROM expense_claim_allocation WHERE claim_id = ?",
                rs -> {
                    ratios.put(rs.getString(1), rs.getInt(2));
                }, claim.claimId());
        OWNER_JDBC.update("DELETE FROM expense_claim_allocation WHERE claim_id = ?", claim.claimId());
        return ratios;
    }

    /**
     * 다른 스레드가 전표 생성 트랜잭션을 열어 둔 채로 마감을 시작. 마감 시작이 SHARE 락에서 기다리는지 보고 커밋을 풀어 줌.
     */
    private long startWhileEntryInFlight(String month, Runnable createEntry) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch entryInserted = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        try {
            Future<?> creator = pool.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                createEntry.run();
                entryInserted.countDown();
                await(commit);
            }));
            assertThat(entryInserted.await(10, TimeUnit.SECONDS)).isTrue();

            Future<ClosingStatusResponse> closing = pool.submit(() -> closingService.start(month, "TEST"));
            assertThatThrownBy(() -> closing.get(2, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);

            commit.countDown();
            creator.get(10, TimeUnit.SECONDS);
            long runId = closing.get(10, TimeUnit.SECONDS).latestRun().closingRunId();
            awaitJob(runId);
            return runId;
        } finally {
            commit.countDown();
            pool.shutdownNow();
        }
    }

    private long startAndWait(String month) throws InterruptedException {
        long runId = closingService.start(month, "TEST").latestRun().closingRunId();
        awaitJob(runId);
        return runId;
    }

    private BatchStatus awaitJob(long runId) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (System.nanoTime() < deadline) {
            Long jobExecutionId = OWNER_JDBC.queryForObject(
                    "SELECT job_execution_id FROM closing_run WHERE closing_run_id = ?", Long.class, runId);
            if (jobExecutionId != null) {
                JobExecution execution = jobExplorer.getJobExecution(jobExecutionId);
                if (execution != null && !execution.isRunning()) {
                    return execution.getStatus();
                }
            }
            Thread.sleep(100);
        }
        throw new AssertionError("마감 배치가 60초 안에 끝나지 않음 closingRunId=" + runId);
    }

    private void markJobKilled(long runId) {
        Long jobExecutionId = OWNER_JDBC.queryForObject(
                "SELECT job_execution_id FROM closing_run WHERE closing_run_id = ?", Long.class, runId);
        OWNER_JDBC.update("UPDATE batch_job_execution SET status = 'STARTED', exit_code = 'UNKNOWN', end_time = NULL "
                + "WHERE job_execution_id = ?", jobExecutionId);
        OWNER_JDBC.update("UPDATE batch_step_execution SET status = 'STARTED', exit_code = 'EXECUTING', end_time = NULL "
                + "WHERE job_execution_id = ?", jobExecutionId);
    }

    private StepExecution lastAllocationStep(long runId) {
        Long jobExecutionId = OWNER_JDBC.queryForObject(
                "SELECT job_execution_id FROM closing_run WHERE closing_run_id = ?", Long.class, runId);
        return jobExplorer.getJobExecution(jobExecutionId).getStepExecutions().stream()
                .filter(step -> step.getStepName().equals("allocationStep"))
                .findFirst().orElseThrow();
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

    private Map<String, Object> run(long runId) {
        return OWNER_JDBC.queryForMap("SELECT target_count, processed_count, last_processed_entry_id, "
                + "allocated_total_amount FROM closing_run WHERE closing_run_id = ?", runId)
                .entrySet().stream()
                .collect(LinkedHashMap::new, (m, e) -> m.put(e.getKey(),
                        e.getValue() == null ? null : narrow((Number) e.getValue(), e.getKey())), Map::putAll);
    }

    private static Object narrow(Number value, String column) {
        return column.endsWith("_COUNT") ? (Object) value.intValue() : (Object) value.longValue();
    }

    private List<String> allocations(String closingMonth) {
        return OWNER_JDBC.queryForList("SELECT journal_entry_id || ' ' || department_code || ' ' || allocated_amount "
                + "|| ' ' || remainder_yn FROM allocation_result WHERE closing_month = ? "
                + "ORDER BY journal_entry_id, department_code", String.class, closingMonth);
    }

    private List<String> allocationsOf(long journalEntryId) {
        return OWNER_JDBC.queryForList("SELECT department_code || ' ' || allocation_rate || ' ' || base_amount || ' ' "
                + "|| allocated_amount || ' ' || remainder_yn FROM allocation_result WHERE journal_entry_id = ? "
                + "ORDER BY department_code", String.class, journalEntryId);
    }

    private long allocatedSum(String closingMonth) {
        return OWNER_JDBC.queryForObject("SELECT NVL(SUM(allocated_amount), 0) FROM allocation_result "
                + "WHERE closing_month = ?", Long.class, closingMonth);
    }

    private static Map<String, Integer> ordered(Object... departmentAndRate) {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (int i = 0; i < departmentAndRate.length; i += 2) {
            map.put((String) departmentAndRate[i], (Integer) departmentAndRate[i + 1]);
        }
        return map;
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
