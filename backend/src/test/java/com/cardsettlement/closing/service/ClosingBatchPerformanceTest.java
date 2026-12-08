package com.cardsettlement.closing.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.cardsettlement.closing.domain.AllocationTarget;
import com.cardsettlement.closing.mapper.AllocationMapper;
import com.cardsettlement.support.FakeCardBillServer;
import com.cardsettlement.support.OracleTestSupport;

/**
 * 월 마감 배치 처리 시간 측정. 전표 N건(기본 10만)을 SQL로 한 번에 넣고 운영과 같은 청크 500으로 돌림.
 * 1회차(신규 배부), 2회차(전부 이미 배부된 재실행), 귀속월 인덱스를 뺀 1회차를 차례로 잼. 기본 test 작업에서는 빠짐.
 */
@Tag("performance")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ClosingBatchPerformanceTest extends OracleTestSupport {

    private static final int ENTRIES = Integer.getInteger("perf.entries", 100_000);
    // 마감월 앞에 같은 건수로 쌓아 둘 지난 달 수. 마감월 전표만 골라 읽는지 보려는 것
    private static final int OTHER_MONTHS = Integer.getInteger("perf.other-months", 3);
    private static final String MONTH = "2018-11";
    private static final String CLOSING_MONTH = "201811";
    private static final String CREATED_BY = "TEST-PERF";
    // 시퀀스가 쓰는 범위와 겹치지 않게 ID를 높은 구간에서 직접 매김
    private static final long ID_BASE = 900_000_000L;
    private static final long WRITER_ID = ID_BASE + 1;
    private static final long APPROVER_ID = ID_BASE + 2;
    private static final long CARD_ID = ID_BASE + 1;
    private static final Path REPORT = Path.of("build", "reports", "performance", "closing-batch.md");

    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);
    private static final FakeCardBillServer CARD_COMPANY = FakeCardBillServer.start(ownerJdbc());
    private static final List<String> RESULTS = new ArrayList<>();
    private static final List<String> PLANS = new ArrayList<>();

    private long expectedTotal;

    @Autowired
    MonthlyClosingService closingService;

    @Autowired
    JobExplorer jobExplorer;

    @Autowired
    AllocationMapper allocationMapper;

    @Value("${closing.chunk-size}")
    int chunkSize;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("external.card-base-url", CARD_COMPANY::baseUrl);
    }

    // OracleTestSupport의 청크 2는 @DynamicPropertySource라 덮을 수 없음. 등록기 빈은 그 뒤에 반영되어 운영값 500으로 되돌림
    @TestConfiguration
    static class ChunkSizeConfig {

        @Bean
        DynamicPropertyRegistrar productionChunkSize() {
            return registry -> registry.add("closing.chunk-size", () -> "500");
        }
    }

    // 스키마는 컨텍스트가 뜰 때 Flyway가 만들므로 인스턴스 주입 뒤에 넣음
    @BeforeAll
    void insertEntries() {
        deleteCreatedData();
        long started = System.nanoTime();
        insertReferenceRows();
        insertClaimsAndEntries();
        gatherStats();
        expectedTotal = OWNER_JDBC.queryForObject("SELECT SUM(jl.amount) FROM journal_line jl "
                + "JOIN journal_entry je ON je.journal_entry_id = jl.journal_entry_id "
                + "WHERE je.accounting_month = ? AND jl.account_code IN ('811', '812', '813')", Long.class, CLOSING_MONTH);
        RESULTS.add("# 월 마감 배치 처리 시간 측정");
        RESULTS.add("");
        RESULTS.add("- 마감월 전표 " + ENTRIES + "건(분개 줄 " + ENTRIES * 3L + "줄), 지난 달 " + OTHER_MONTHS + "개월치 "
                + (long) OTHER_MONTHS * ENTRIES + "건이 먼저 쌓여 있음. 청크 " + chunkSize + "건");
        RESULTS.add("- 결의 70%는 1부서 100%, 20%는 70/30, 10%는 50/30/20 배부");
        RESULTS.add("- 데이터 준비 " + seconds(Duration.ofNanos(System.nanoTime() - started)));
        RESULTS.add("");
        RESULTS.add("| 경우 | 결과 | 배부 Step | 청구 대사 Step | 전체 | 읽은 전표 | 커밋 수 | 배부 행 |");
        RESULTS.add("| --- | --- | --- | --- | --- | --- | --- | --- |");
    }

    @AfterAll
    void writeReportAndClean() throws IOException {
        try {
            Files.createDirectories(REPORT.getParent());
            RESULTS.add("");
            RESULTS.add("## 배부 대상 읽기 쿼리의 실제 실행 계획 (두 번째 페이지부터 쓰는 SQL)");
            RESULTS.add("");
            RESULTS.addAll(PLANS);
            Files.write(REPORT, RESULTS, StandardCharsets.UTF_8);
            System.out.println(String.join(System.lineSeparator(), RESULTS));
            System.out.println("측정 결과 파일: " + REPORT.toAbsolutePath());
        } finally {
            try {
                deleteCreatedData();
            } finally {
                OWNER_DATA_SOURCE.destroy();
            }
        }
    }

    @Test
    @Order(1)
    @DisplayName("1회차: 전표 N건을 처음 배부하고, 청구액이 1건 틀려 건별 대사까지 함")
    void firstRun() throws Exception {
        assertThat(chunkSize).as("운영과 같은 청크 크기로 재야 함").isEqualTo(500);
        // 마감월 첫 거래의 청구액을 틀리게 함
        CARD_COMPANY.wrongBill(approvalNo((long) OTHER_MONTHS * ENTRIES + 1), 1000);
        try {
            long runId = startAndWait();
            record("1회차(인덱스 있음)", runId);
            PLANS.add("### 인덱스 있음");
            PLANS.add(readOnlyTime());
            PLANS.addAll(readerPlan());
            assertThat(runStatus(runId)).isEqualTo("MISMATCH");
            assertAllocatedOnce();
        } finally {
            CARD_COMPANY.reset();
        }
    }

    @Test
    @Order(2)
    @DisplayName("2회차: 모든 전표가 이미 배부되어 있어 배부 행마다 UNIQUE 위반을 건너뜀")
    void rerunAfterMismatch() throws Exception {
        long runId = startAndWait();
        record("2회차 재실행(모두 이미 배부)", runId);
        assertThat(runStatus(runId)).isEqualTo("CONFIRMED");
        assertAllocatedOnce();
    }

    @Test
    @Order(3)
    @DisplayName("귀속월 인덱스를 빼고 1회차를 다시 잼")
    void firstRunWithoutMonthIndex() throws Exception {
        deleteClosingRows();
        OWNER_JDBC.execute("DROP INDEX ix_journal_entry_01");
        try {
            long runId = startAndWait();
            record("1회차(귀속월 인덱스 없음)", runId);
            PLANS.add("### 귀속월 인덱스 없음");
            PLANS.add(readOnlyTime());
            PLANS.addAll(readerPlan());
            assertThat(runStatus(runId)).isEqualTo("CONFIRMED");
            assertAllocatedOnce();
        } finally {
            OWNER_JDBC.execute("CREATE INDEX ix_journal_entry_01 ON journal_entry (accounting_month, journal_entry_id)");
        }
    }

    private static void insertReferenceRows() {
        for (int i = 1; i <= 3; i++) {
            OWNER_JDBC.update("INSERT INTO department (department_code, department_name, created_by, updated_by) "
                    + "VALUES (?, ?, ?, ?)", "PF0" + i, "성능측정부서" + i, CREATED_BY, CREATED_BY);
        }
        insertMember(WRITER_ID, "사원");
        insertMember(APPROVER_ID, "팀장");
        OWNER_JDBC.update("INSERT INTO corporate_card (card_id, card_company_code, card_ref_no, card_no_last4, "
                + "holder_member_id, department_code, created_by, updated_by) VALUES (?, 'C01', 'PERF-REF', '1234', ?, "
                + "'PF01', ?, ?)", CARD_ID, WRITER_ID, CREATED_BY, CREATED_BY);
    }

    private static void insertMember(long memberId, String position) {
        OWNER_JDBC.update("INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, "
                + "position_name, created_by, updated_by) VALUES (?, ?, 'x', ?, 'PF01', ?, ?, ?)",
                memberId, "perf" + memberId, "측정" + memberId, position, CREATED_BY, CREATED_BY);
    }

    /**
     * 결의 1건 = 카드 거래 1건 = 전표 1장(비용, 부가세대급금 차변 / 미지급금 대변). 승인 서비스가 만드는 모양과 같음.
     * 결의 10건 중 7건은 1부서 100%, 2건은 70/30, 1건은 50/30/20으로 배부해 끝전 처리도 함께 돌게 함.
     * 지난 달 전표를 먼저 넣어 ID가 더 작음. 운영에서 전표 ID가 승인 순서대로 커지는 것과 같은 모양
     */
    private static void insertClaimsAndEntries() {
        for (int i = OTHER_MONTHS; i >= 1; i--) {
            insertMonth(YearMonth.parse(MONTH).minusMonths(i), (long) (OTHER_MONTHS - i) * ENTRIES);
        }
        insertMonth(YearMonth.parse(MONTH), (long) OTHER_MONTHS * ENTRIES);
    }

    private static void insertMonth(YearMonth month, long offset) {
        String rows = "SELECT n, 1000 + MOD(n * 7919, 99000) AS supply, TRUNC((1000 + MOD(n * 7919, 99000)) / 10) AS vat "
                + "FROM (SELECT " + offset + " + LEVEL AS n FROM DUAL CONNECT BY LEVEL <= " + ENTRIES + ")";
        String firstDay = "TIMESTAMP '" + month.atDay(1) + " 09:00:00'";
        String nextMonth = "DATE '" + month.plusMonths(1).atDay(1) + "'";
        String accountingMonth = "'" + month.format(DateTimeFormatter.ofPattern("yyyyMM")) + "'";

        OWNER_JDBC.update("INSERT INTO card_transaction (card_transaction_id, card_company_code, approval_no, "
                + "transaction_type, card_id, transacted_at, total_amount, supply_amount, vat_amount, merchant_name, "
                + "registered_at, received_at, created_by) "
                + "SELECT " + ID_BASE + " + n, 'C01', 'PF' || LPAD(n, 8, '0'), 'APPROVAL', " + CARD_ID + ", "
                + firstDay + " + NUMTODSINTERVAL(MOD(n, 40000), 'MINUTE'), supply + vat, supply, vat, "
                + "'성능측정가맹점', " + nextMonth + ", " + nextMonth + ", ? FROM (" + rows + ")", CREATED_BY);

        OWNER_JDBC.update("INSERT INTO expense_claim (claim_id, writer_member_id, approver_member_id, claim_status, "
                + "idempotency_key, submitted_at, decided_at, created_by, updated_by) "
                + "SELECT " + ID_BASE + " + n, " + WRITER_ID + ", " + APPROVER_ID + ", 'APPROVED', 'PERF-' || n, "
                + nextMonth + ", " + nextMonth + ", ?, ? FROM (" + rows + ")", CREATED_BY, CREATED_BY);

        insertRatio(rows, "MOD(n, 10) < 7", 1, "'PF0' || (MOD(n, 3) + 1)", 100);
        insertRatio(rows, "MOD(n, 10) IN (7, 8)", 1, "'PF01'", 70);
        insertRatio(rows, "MOD(n, 10) IN (7, 8)", 2, "'PF02'", 30);
        insertRatio(rows, "MOD(n, 10) = 9", 1, "'PF01'", 50);
        insertRatio(rows, "MOD(n, 10) = 9", 2, "'PF02'", 30);
        insertRatio(rows, "MOD(n, 10) = 9", 3, "'PF03'", 20);

        OWNER_JDBC.update("INSERT INTO journal_entry (journal_entry_id, entry_no, entry_type, entry_date, accounting_month, "
                + "source_claim_id, description, created_by) "
                + "SELECT " + ID_BASE + " + n, 'JEPF' || LPAD(n, 10, '0'), 'NORMAL', " + nextMonth + ", "
                + accountingMonth + ", " + ID_BASE + " + n, '성능측정 ' || n, ? FROM (" + rows + ")", CREATED_BY);

        insertLine(rows, 1, "'81' || (MOD(n, 3) + 1)", "D", "supply");
        insertLine(rows, 2, "'135'", "D", "vat");
        insertLine(rows, 3, "'253'", "C", "supply + vat");
    }

    private static void insertRatio(String rows, String condition, int seq, String departmentExpression, int rate) {
        OWNER_JDBC.update("INSERT INTO expense_claim_allocation (claim_allocation_id, claim_id, department_code, "
                + "allocation_rate, created_by, updated_by) "
                + "SELECT (" + ID_BASE + " + n) * 10 + " + seq + ", " + ID_BASE + " + n, " + departmentExpression + ", "
                + rate + ", ?, ? FROM (" + rows + ") WHERE " + condition, CREATED_BY, CREATED_BY);
    }

    private static void insertLine(String rows, int lineNo, String accountExpression, String debitCredit,
                                   String amountExpression) {
        OWNER_JDBC.update("INSERT INTO journal_line (journal_line_id, journal_entry_id, line_no, account_code, "
                + "debit_credit_type, amount, department_code, card_company_code, card_transaction_id, created_by) "
                + "SELECT (" + ID_BASE + " + n) * 10 + " + lineNo + ", " + ID_BASE + " + n, " + lineNo + ", "
                + accountExpression + ", '" + debitCredit + "', " + amountExpression + ", 'PF01', 'C01', "
                + ID_BASE + " + n, ? FROM (" + rows + ")", CREATED_BY);
    }

    // 대량으로 넣은 직후라 통계가 없으면 옵티마이저가 운영과 다른 실행 계획을 고를 수 있음
    private static void gatherStats() {
        for (String table : List.of("CARD_TRANSACTION", "EXPENSE_CLAIM", "EXPENSE_CLAIM_ALLOCATION", "JOURNAL_ENTRY",
                "JOURNAL_LINE", "ALLOCATION_RESULT")) {
            OWNER_JDBC.execute("BEGIN DBMS_STATS.GATHER_TABLE_STATS(USER, '" + table + "', cascade => TRUE); END;");
        }
    }

    private long startAndWait() throws InterruptedException {
        long runId = closingService.start(MONTH, "PERF").latestRun().closingRunId();
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(30);
        while (System.nanoTime() < deadline) {
            JobExecution execution = jobExecution(runId);
            if (execution != null && !execution.isRunning()) {
                return runId;
            }
            Thread.sleep(500);
        }
        throw new AssertionError("마감 배치가 30분 안에 끝나지 않음 closingRunId=" + runId);
    }

    private void record(String label, long runId) {
        JobExecution execution = jobExecution(runId);
        StepExecution allocation = step(execution, "allocationStep");
        StepExecution recon = step(execution, "cardBillReconStep");
        Duration total = Duration.between(execution.getStartTime(), execution.getEndTime());
        int rows = OWNER_JDBC.queryForObject("SELECT COUNT(*) FROM allocation_result WHERE closing_month = ?",
                Integer.class, CLOSING_MONTH);
        RESULTS.add("| " + label + " | " + runStatus(runId) + " | "
                + seconds(Duration.between(allocation.getStartTime(), allocation.getEndTime())) + " | "
                + seconds(Duration.between(recon.getStartTime(), recon.getEndTime())) + " | " + seconds(total) + " | "
                + allocation.getReadCount() + " | " + allocation.getCommitCount() + " | " + rows + " |");
    }

    // 끝전을 더한 뒤에도 배부 합계 = 비용 원 금액이고, 전표마다 배부가 한 번씩만 들어감
    private void assertAllocatedOnce() {
        assertThat(OWNER_JDBC.queryForObject("SELECT NVL(SUM(allocated_amount), 0) FROM allocation_result "
                + "WHERE closing_month = ?", Long.class, CLOSING_MONTH)).isEqualTo(expectedTotal);
        assertThat(OWNER_JDBC.queryForObject("SELECT COUNT(DISTINCT journal_entry_id) FROM allocation_result "
                + "WHERE closing_month = ?", Integer.class, CLOSING_MONTH)).isEqualTo(ENTRIES);
    }

    // 배치와 같은 매퍼로 쓰기 없이 마감월 전표를 끝까지 읽기만 함. 배부 Step 시간 중 읽기 몫을 가늠하려는 것
    private String readOnlyTime() {
        long started = System.nanoTime();
        int pages = 0;
        Long after = null;
        List<AllocationTarget> page;
        while (!(page = allocationMapper.selectTargets(CLOSING_MONTH, after, chunkSize)).isEmpty()) {
            after = page.get(page.size() - 1).journalEntryId();
            pages++;
        }
        return "- 읽기 쿼리만 " + pages + "페이지: " + seconds(Duration.ofNanos(System.nanoTime() - started));
    }

    /**
     * 배치가 방금 실행한 배부 대상 읽기 쿼리(두 번째 페이지부터 쓰는 모양)의 실제 실행 계획. V$SQL은 system 계정으로 봄
     */
    private static List<String> readerPlan() {
        JdbcTemplate system = new JdbcTemplate(new DriverManagerDataSource(ORACLE.getJdbcUrl(), "system",
                ORACLE.getPassword()));
        // 바인드 값에 따라 자식 커서가 여럿 생길 수 있어 가장 최근에 쓴 것 하나만 봄
        Map<String, Object> cursor = system.queryForMap("SELECT sql_id, child_number FROM v$sql "
                + "WHERE sql_text LIKE '/* AllocationMapper.selectTargets */%' AND UPPER(sql_text) LIKE '%JOURNAL_ENTRY_ID >%' "
                + "ORDER BY last_active_time DESC FETCH FIRST 1 ROW ONLY");
        List<String> plan = new ArrayList<>(List.of("```"));
        plan.addAll(system.queryForList("SELECT plan_table_output FROM TABLE(DBMS_XPLAN.DISPLAY_CURSOR(?, ?, "
                + "'BASIC +ROWS +PREDICATE'))", String.class, cursor.get("SQL_ID"), cursor.get("CHILD_NUMBER")));
        plan.add("```");
        return plan;
    }

    private JobExecution jobExecution(long runId) {
        Long jobExecutionId = OWNER_JDBC.queryForObject(
                "SELECT job_execution_id FROM closing_run WHERE closing_run_id = ?", Long.class, runId);
        return jobExecutionId == null ? null : jobExplorer.getJobExecution(jobExecutionId);
    }

    private static StepExecution step(JobExecution execution, String name) {
        return execution.getStepExecutions().stream()
                .filter(step -> step.getStepName().equals(name))
                .findFirst().orElseThrow();
    }

    private String runStatus(long runId) {
        return OWNER_JDBC.queryForObject("SELECT run_status FROM closing_run WHERE closing_run_id = ?",
                String.class, runId);
    }

    private static String approvalNo(long n) {
        return "PF" + String.format("%08d", n);
    }

    private static String seconds(Duration duration) {
        return String.format("%.1f초", duration.toMillis() / 1000.0);
    }

    private static void deleteClosingRows() {
        String runs = "SELECT closing_run_id FROM closing_run WHERE closing_month = '" + CLOSING_MONTH + "'";
        OWNER_JDBC.update("DELETE FROM recon_result WHERE closing_run_id IN (" + runs + ")");
        OWNER_JDBC.update("DELETE FROM card_bill WHERE closing_run_id IN (" + runs + ")");
        OWNER_JDBC.update("DELETE FROM allocation_result WHERE closing_month = ?", CLOSING_MONTH);
        OWNER_JDBC.update("DELETE FROM closing_run WHERE closing_month = ?", CLOSING_MONTH);
    }

    private static void deleteCreatedData() {
        deleteClosingRows();
        OWNER_JDBC.update("DELETE FROM journal_line WHERE created_by = ?", CREATED_BY);
        OWNER_JDBC.update("DELETE FROM journal_entry WHERE created_by = ?", CREATED_BY);
        OWNER_JDBC.update("DELETE FROM expense_claim_allocation WHERE created_by = ?", CREATED_BY);
        OWNER_JDBC.update("DELETE FROM expense_claim WHERE created_by = ?", CREATED_BY);
        OWNER_JDBC.update("DELETE FROM card_transaction WHERE created_by = ?", CREATED_BY);
        OWNER_JDBC.update("DELETE FROM corporate_card WHERE created_by = ?", CREATED_BY);
        OWNER_JDBC.update("DELETE FROM member WHERE created_by = ?", CREATED_BY);
        OWNER_JDBC.update("DELETE FROM department WHERE created_by = ?", CREATED_BY);
    }
}
