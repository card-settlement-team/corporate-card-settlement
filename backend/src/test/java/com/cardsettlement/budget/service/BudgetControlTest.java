package com.cardsettlement.budget.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

import com.cardsettlement.approval.dto.ClaimDecisionResult;
import com.cardsettlement.approval.service.ClaimApprovalService;
import com.cardsettlement.auth.security.JwtTokenProvider;
import com.cardsettlement.budget.dto.BudgetTransferRequest;
import com.cardsettlement.budget.mapper.BudgetTransferMapper;
import com.cardsettlement.budget.mapper.BudgetUsageMapper;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.idempotency.IdempotencyRequest;
import com.cardsettlement.ledger.domain.JournalEntry;
import com.cardsettlement.ledger.dto.ReversalResult;
import com.cardsettlement.ledger.service.JournalReversalService;
import com.cardsettlement.support.ApprovalFixture;
import com.cardsettlement.support.ApprovalFixture.CardTx;
import com.cardsettlement.support.ApprovalFixture.SubmittedClaim;
import com.cardsettlement.support.OracleTestSupport;
import com.cardsettlement.support.TransferFixture;
import com.cardsettlement.support.TransferFixture.FinanceMember;

/**
 * 예산 통제: 결의 승인 때 배부 부서 예산 차감, 반대 분개 때 복원. 예산 이동과 같은 부서 코드 오름차순 잠금.
 * 테스트마다 새 부서와 2015년 다른 달을 써서 V7 시연 예산에 기대지 않음.
 * 보호 장치를 뺀 실험은 차감 경로를 테스트 안에서 다시 짜서 실제 Oracle, 실제 스레드로 돌림.
 */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class BudgetControlTest extends OracleTestSupport {

    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);
    private static final String CREATED_BY = "TEST-BUD-003";
    private static final String FINANCE_CREATED_BY = "TEST-BUD-003-F";
    private static final int ORA_DEADLOCK = 60;
    private static final List<Integer> ORA_WAIT_TIMEOUT = List.of(54, 30006);

    private final ApprovalFixture fixture = new ApprovalFixture(OWNER_JDBC, CREATED_BY);

    @Autowired
    ClaimApprovalService approvalService;

    @Autowired
    JournalReversalService reversalService;

    @Autowired
    BudgetControlService budgetControlService;

    @Autowired
    BudgetTransferService budgetTransferService;

    @Autowired
    BudgetTransferMapper budgetTransferMapper;

    @Autowired
    BudgetUsageMapper budgetUsageMapper;

    @Autowired
    TransactionTemplate transactionTemplate;

    @Autowired
    JdbcTemplate appJdbc;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JwtTokenProvider jwtTokenProvider;

    @AfterEach
    void deleteClosingRuns() {
        OWNER_JDBC.update("DELETE FROM closing_run WHERE created_by = ?", CREATED_BY);
    }

    @AfterAll
    static void deleteCreatedData() throws InterruptedException {
        try {
            new ApprovalFixture(OWNER_JDBC, CREATED_BY).deleteCreatedData();
            new TransferFixture(OWNER_JDBC, FINANCE_CREATED_BY).deleteCreatedData();
        } finally {
            OWNER_DATA_SOURCE.destroy();
        }
    }

    @Test
    @DisplayName("승인하면 전표 비용 합계를 배부 비율로 나눠 부서마다 잔액 −, 사용액 +, 사용 이력(USE) 1행. 예산월은 전표 귀속월")
    void approveDeductsByAllocation() {
        SubmittedClaim claim = fixture.submittedClaim(
                new CardTx(LocalDateTime.of(2015, 1, 5, 9, 0), 11000, 10000, 1000),
                new CardTx(LocalDateTime.of(2015, 1, 6, 9, 0), 5500, 5000, 500));
        List<String> depts = departments(2);
        String d1 = depts.get(0);
        String d2 = depts.get(1);
        fixture.allocate(claim.claimId(), ordered(d1, 70, d2, 30));
        fixture.budget(d1, "201501", 100_000L);
        fixture.budget(d2, "201501", 100_000L);

        long entryId = approve(claim).journalEntryId();

        // 비용 = 공급가 합 15,000(부가세대급금은 자산이라 빠짐). 70% 10,500, 30% 4,500
        assertThat(budget(d1, "201501")).isEqualTo("100000:89500:10500");
        assertThat(budget(d2, "201501")).isEqualTo("100000:95500:4500");
        assertThat(usages(entryId)).containsExactly(
                d1 + " 201501 USE 10500 " + claim.claimId() + " " + claim.approverLoginId(),
                d2 + " 201501 USE 4500 " + claim.claimId() + " " + claim.approverLoginId());
        assertInvariant(d1, "201501");
        assertInvariant(d2, "201501");
    }

    @Test
    @DisplayName("비율로 나눈 원 미만은 절사하고 끝전은 비율이 가장 큰 부서에 더해 차감 합계 = 전표 비용. 마감 배부와 같은 금액")
    void remainderGoesToLargestRate() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(LocalDateTime.of(2015, 2, 5, 9, 0), 1101, 1001, 100));
        List<String> depts = departments(3);
        String d1 = depts.get(0);
        String d2 = depts.get(1);
        String d3 = depts.get(2);
        fixture.allocate(claim.claimId(), ordered(d1, 33, d2, 33, d3, 34));

        long entryId = approve(claim).journalEntryId();

        // 1001 × 33% = 330.33 → 330, 34% = 340.34 → 340. 끝전 1원은 34% 부서
        assertThat(usages(entryId)).extracting(row -> row.split(" ")[3]).containsExactly("330", "330", "341");
    }

    @Test
    @DisplayName("한 부서라도 잔액이 모자라면 409 BUDGET_INSUFFICIENT와 거절 사유 로그. 앞 부서 차감, 전표, 결재 이력까지 모두 롤백되고 결의는 SUBMITTED")
    void insufficientRollsBackWholeApproval(CapturedOutput output) {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(LocalDateTime.of(2015, 3, 5, 9, 0), 11000, 10000, 1000));
        List<String> depts = departments(2);
        String d1 = depts.get(0);
        String d2 = depts.get(1);
        fixture.allocate(claim.claimId(), ordered(d1, 50, d2, 50));
        fixture.budget(d1, "201503", 1_000_000L);
        fixture.budget(d2, "201503", 4_999L);

        assertThatThrownBy(() -> approve(claim))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(ErrorCode.BUDGET_INSUFFICIENT);
                    assertThat(e.getDisplayMessage()).isEqualTo("부서 예산 잔액이 부족합니다. 예산 이동 후 다시 승인해 주세요.");
                });

        assertThat(output.getOut()).contains("예산 부족 승인 거절 결의=" + claim.claimId() + " 부서=" + d2
                + " 예산월=201503 잔액=4999 필요=5000");
        assertThat(budget(d1, "201503")).isEqualTo("1000000:1000000:0");
        assertThat(budget(d2, "201503")).isEqualTo("4999:4999:0");
        assertThat(claimStatus(claim)).isEqualTo("SUBMITTED");
        assertThat(count("SELECT COUNT(*) FROM journal_entry WHERE source_claim_id = ?", claim.claimId())).isZero();
        assertThat(count("SELECT COUNT(*) FROM approval_history WHERE claim_id = ?", claim.claimId())).isZero();
        assertThat(count("SELECT COUNT(*) FROM budget_usage WHERE claim_id = ?", claim.claimId())).isZero();

        // 잔액과 같은 금액까지는 승인. 예산을 옮긴 뒤 다시 승인하는 시연 흐름
        fixture.budget(d2, "201503", 5_000L);
        approve(claim);
        assertThat(budget(d2, "201503")).isEqualTo("5000:0:5000");
    }

    @Test
    @DisplayName("배부 부서의 귀속월 예산 행이 없으면 409 BUDGET_NOT_ALLOCATED이고 결의는 SUBMITTED")
    void notAllocated() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(LocalDateTime.of(2015, 4, 5, 9, 0), 11000, 10000, 1000));
        String noBudget = fixture.newDepartment();
        // allocate가 넣은 기본 예산을 지워 예산 행이 없는 부서를 만듦
        fixture.allocate(claim.claimId(), Map.of(noBudget, 100));
        OWNER_JDBC.update("DELETE FROM department_budget WHERE department_code = ?", noBudget);

        assertThatThrownBy(() -> approve(claim))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.BUDGET_NOT_ALLOCATED));
        assertThat(claimStatus(claim)).isEqualTo("SUBMITTED");
    }

    @Test
    @DisplayName("결재 API: 예산이 모자라면 409와 승인 화면 문구를 돌려준다")
    void approveApiInsufficient() throws Exception {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(LocalDateTime.of(2015, 5, 5, 9, 0), 11000, 10000, 1000));
        fixture.assignManager(claim.departmentCode(), claim.approverId());
        fixture.budget(claim.departmentCode(), "201505", 9_999L);

        mockMvc.perform(post("/api/claims/{claimId}/approve", claim.claimId())
                        .header("Authorization", "Bearer " + jwtTokenProvider.createToken(claim.approverId())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BUDGET_INSUFFICIENT"))
                .andExpect(jsonPath("$.message").value("부서 예산 잔액이 부족합니다. 예산 이동 후 다시 승인해 주세요."));
    }

    @Test
    @DisplayName("다른 처리가 예산 행을 2초 넘게 잡고 있으면 409 LOCK_TIMEOUT과 경고 로그. 승인 전체가 롤백되고, 풀린 뒤 다시 승인하면 된다")
    void lockTimeout(CapturedOutput output) throws Exception {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(LocalDateTime.of(2015, 6, 5, 9, 0), 11000, 10000, 1000));
        String dept = claim.departmentCode();

        try (Connection holder = DriverManager.getConnection(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD)) {
            holder.setAutoCommit(false);
            try (Statement statement = holder.createStatement()) {
                statement.execute("SELECT * FROM department_budget WHERE department_code = '" + dept
                        + "' AND budget_month = '201506' FOR UPDATE");
            }

            long started = System.nanoTime();
            assertThatThrownBy(() -> approve(claim))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.LOCK_TIMEOUT));
            assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isGreaterThanOrEqualTo(1_900L);
            holder.rollback();
        }

        assertThat(output.getOut()).contains("예산 행 락 대기 초과 부서=" + dept + " 예산월=201506");
        assertThat(claimStatus(claim)).isEqualTo("SUBMITTED");
        assertThat(count("SELECT COUNT(*) FROM journal_entry WHERE source_claim_id = ?", claim.claimId())).isZero();

        approve(claim);
        assertThat(claimStatus(claim)).isEqualTo("APPROVED");
    }

    @Test
    @DisplayName("[11장] 잔액 100만 부서에 30만짜리 결의 10건을 동시에 승인하면 3건만 승인, 7건은 409. 초과 승인 0건이고 '예산액 + 받은 이동 − 보낸 이동 = 잔액 + 사용액' 유지")
    void concurrentApprovalsNeverExceedBalance() throws Exception {
        String dept = fixture.newDepartment();
        fixture.budget(dept, "201507", 1_000_000L);
        List<SubmittedClaim> claims = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            SubmittedClaim claim = fixture.submittedClaim(
                    new CardTx(LocalDateTime.of(2015, 7, 5, 9, 0).plusMinutes(i), 330_000, 300_000, 30_000));
            fixture.allocate(claim.claimId(), Map.of(dept, 100));
            claims.add(claim);
        }

        List<Object> results = runConcurrently(10, i -> approve(claims.get(i)));

        assertThat(results).filteredOn(ClaimDecisionResult.class::isInstance).hasSize(3);
        assertThat(results).filteredOn(BusinessException.class::isInstance).hasSize(7)
                .allSatisfy(e -> assertThat(((BusinessException) e).getErrorCode())
                        .isEqualTo(ErrorCode.BUDGET_INSUFFICIENT));
        assertThat(budget(dept, "201507")).isEqualTo("1000000:100000:900000");
        assertThat(claims.stream().map(this::claimStatus).filter("APPROVED"::equals)).hasSize(3);
        assertThat(count("SELECT COUNT(*) FROM budget_usage WHERE department_code = ?", dept)).isEqualTo(3);
        assertInvariant(dept, "201507");
    }

    @Test
    @DisplayName("[보호 장치 제거] 예산 행을 잠그지 않고 읽은 잔액으로 덮어쓰면 6건이 모두 같은 잔액을 보고 승인돼 예산 100만에 180만이 승인되고 사용액은 30만만 남는다")
    void withoutRowLockLostUpdate() throws Exception {
        String dept = fixture.newDepartment();
        fixture.budget(dept, "201508", 1_000_000L);
        CyclicBarrier allRead = new CyclicBarrier(6);

        List<Object> results = runConcurrently(6, i -> deductWithoutLock(dept, "201508", 300_000L, allRead));

        long approved = results.stream().filter("APPROVED"::equals).count();
        System.out.printf("예산 행 락 없음: 승인 %d건(%d원), 남은 잔액:사용액 %s%n", approved, approved * 300_000L,
                budget(dept, "201508").substring(8));
        // 잠갔다면 3건(90만)만 승인
        assertThat(approved).isEqualTo(6);
        assertThat(approved * 300_000L).isGreaterThan(1_000_000L);
        // 마지막 커밋이 앞 커밋을 덮어써 사용액이 승인 합계와 다름(갱신 분실)
        assertThat(budget(dept, "201508")).isEqualTo("1000000:700000:300000");
    }

    @Test
    @DisplayName("[11장] 두 부서에 걸친 결의 승인 20건과 A→B, B→A 예산 이동 20건을 동시에 돌리면 40건 모두 성공. 교착과 락 대기 초과 없이 두 부서 등식 유지")
    void approvalsAndTransfersWithoutDeadlock() throws Exception {
        List<String> depts = departments(2);
        String a = depts.get(0);
        String b = depts.get(1);
        fixture.budget(a, "201509", 10_000_000L);
        fixture.budget(b, "201509", 10_000_000L);
        List<SubmittedClaim> claims = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            SubmittedClaim claim = fixture.submittedClaim(
                    new CardTx(LocalDateTime.of(2015, 9, 5, 9, 0).plusMinutes(i), 11_000, 10_000, 1_000));
            // 배부 순서는 B 먼저. 잠금은 배부 순서가 아니라 부서 코드 순서
            fixture.allocate(claim.claimId(), ordered(b, 60, a, 40));
            claims.add(claim);
        }
        FinanceMember finance = new TransferFixture(OWNER_JDBC, FINANCE_CREATED_BY).financeMember();

        List<Object> results = runConcurrently(40, i -> {
            if (i % 2 == 0) {
                return approve(claims.get(i / 2));
            }
            return i % 4 == 1 ? transfer(finance, "2015-09", a, b, 10_000L) : transfer(finance, "2015-09", b, a, 7_000L);
        });

        assertThat(results).noneMatch(Exception.class::isInstance);
        // 승인 20건 × 비용 1만: A 4천씩 8만, B 6천씩 12만. 이동: A→B 1만 × 10, B→A 7천 × 10
        assertThat(budget(a, "201509")).isEqualTo("10000000:9890000:80000");
        assertThat(budget(b, "201509")).isEqualTo("10000000:9910000:120000");
        assertInvariant(a, "201509");
        assertInvariant(b, "201509");
    }

    @Test
    @DisplayName("[보호 장치 제거] 승인이 부서 코드 정렬 없이 배부 순서(B → A)로 잠그고 예산 이동은 A → B로 잠그면, 서로의 둘째 행을 기다리다 2초 락 대기 초과로 실패한다")
    void withoutSortApprovalAndTransferFail() throws Exception {
        List<String> depts = departments(2);
        String a = depts.get(0);
        String b = depts.get(1);
        fixture.budget(a, "201510", 10_000_000L);
        fixture.budget(b, "201510", 10_000_000L);

        List<Object> results = runConcurrently(50, i -> i % 2 == 0
                ? deductInTestPath("201510", List.of(b, a))
                : transferInTestPath("201510", a, b));

        List<Integer> oracleErrors = results.stream().filter(Exception.class::isInstance)
                .map(e -> oracleErrorCode((Exception) e)).toList();
        System.out.printf("승인 락 순서 없음: 성공 %d, 락 대기 초과 %d, ORA-00060 %d%n",
                results.size() - oracleErrors.size(),
                oracleErrors.stream().filter(ORA_WAIT_TIMEOUT::contains).count(),
                oracleErrors.stream().filter(code -> code == ORA_DEADLOCK).count());
        // WAIT 2가 Oracle 교착 감지(약 3초)보다 먼저 끝나 교착이 락 대기 초과로 드러남
        assertThat(oracleErrors).isNotEmpty().allMatch(ORA_WAIT_TIMEOUT::contains);
        // 실패한 요청은 통째로 롤백. 돈은 맞지만 요청이 실패함(테스트 경로라 사용 이력은 없음)
        assertBalanceEquation(a, "201510");
        assertBalanceEquation(b, "201510");
    }

    @Test
    @DisplayName("같은 실험에서 승인도 부서 코드 오름차순(A → B)으로 잠그면 첫 잠금과 둘째 잠금 사이를 벌려도 50건 모두 성공한다")
    void withSortSamePathSucceeds() throws Exception {
        List<String> depts = departments(2);
        String a = depts.get(0);
        String b = depts.get(1);
        fixture.budget(a, "201511", 10_000_000L);
        fixture.budget(b, "201511", 10_000_000L);

        List<Object> results = runConcurrently(50, i -> i % 2 == 0
                ? deductInTestPath("201511", List.of(a, b))
                : transferInTestPath("201511", a, b));

        assertThat(results).noneMatch(Exception.class::isInstance);
        // 차감 25건 × 각 부서 1천, 이동 A→B 1만 × 25
        assertThat(budget(a, "201511")).isEqualTo("10000000:9725000:25000");
        assertThat(budget(b, "201511")).isEqualTo("10000000:10225000:25000");
    }

    @Test
    @DisplayName("결의의 거래 하나가 취소되면 반대 분개와 같은 트랜잭션에서 그 거래 비용을 같은 비율로 나눠 원 전표의 예산월에 되돌린다(RESTORE)")
    void reversalRestoresBudget() {
        SubmittedClaim claim = fixture.submittedClaim(
                new CardTx(LocalDateTime.of(2016, 1, 5, 9, 0), 11000, 10000, 1000),
                new CardTx(LocalDateTime.of(2016, 1, 6, 9, 0), 5500, 5000, 500));
        List<String> depts = departments(2);
        String d1 = depts.get(0);
        String d2 = depts.get(1);
        fixture.allocate(claim.claimId(), ordered(d1, 70, d2, 30));
        fixture.budget(d1, "201601", 100_000L);
        fixture.budget(d2, "201601", 100_000L);
        approve(claim);
        long cancelId = fixture.cancel(claim.cardTransactionIds().get(1), LocalDateTime.of(2016, 1, 20, 9, 0));

        reversalService.reversePendingCancels("TEST");

        long reversalId = reversalIdOf(cancelId);
        // 취소 거래 비용 5,000: 70% 3,500, 30% 1,500
        assertThat(usages(reversalId)).containsExactly(
                d1 + " 201601 RESTORE 3500 " + claim.claimId() + " TEST",
                d2 + " 201601 RESTORE 1500 " + claim.claimId() + " TEST");
        assertThat(budget(d1, "201601")).isEqualTo("100000:93000:7000");
        assertThat(budget(d2, "201601")).isEqualTo("100000:97000:3000");
        assertInvariant(d1, "201601");
        assertInvariant(d2, "201601");
    }

    @Test
    @DisplayName("원 전표의 달이 확정돼 반대 분개가 다음 달로 가도 예산은 차감했던 달로 되돌린다")
    void restoresToOriginalBudgetMonth() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(LocalDateTime.of(2016, 2, 5, 9, 0), 11000, 10000, 1000));
        approve(claim);
        insertClosingRun("201602", "CONFIRMED");
        long cancelId = fixture.cancel(claim.cardTransactionIds().get(0), LocalDateTime.of(2016, 2, 25, 9, 0));

        reversalService.reversePendingCancels("TEST");

        long reversalId = reversalIdOf(cancelId);
        assertThat(appJdbc.queryForObject("SELECT accounting_month FROM journal_entry WHERE journal_entry_id = ?",
                String.class, reversalId)).isEqualTo("201603");
        assertThat(usages(reversalId)).containsExactly(
                claim.departmentCode() + " 201602 RESTORE 10000 " + claim.claimId() + " TEST");
        assertThat(budget(claim.departmentCode(), "201602")).endsWith(":0");
        assertThat(budget(claim.departmentCode(), "201603")).endsWith(":0");
    }

    @Test
    @DisplayName("거래별 끝전이 원 전표와 달라도 부서별 복원은 남은 사용액까지만. 두 거래를 모두 취소해도 사용액이 음수가 되지 않는다")
    void restoreCappedByRemainingUsage() {
        SubmittedClaim claim = fixture.submittedClaim(
                new CardTx(LocalDateTime.of(2016, 3, 5, 9, 0), 1, 1, 0),
                new CardTx(LocalDateTime.of(2016, 3, 6, 9, 0), 1, 1, 0));
        List<String> depts = departments(2);
        String d1 = depts.get(0);
        String d2 = depts.get(1);
        fixture.allocate(claim.claimId(), ordered(d1, 50, d2, 50));
        long entryId = approve(claim).journalEntryId();
        // 비용 2원을 50:50 → 1원씩
        assertThat(usages(entryId)).extracting(row -> row.split(" ")[3]).containsExactly("1", "1");

        fixture.cancel(claim.cardTransactionIds().get(0), LocalDateTime.of(2016, 3, 20, 9, 0));
        reversalService.reversePendingCancels("TEST");
        fixture.cancel(claim.cardTransactionIds().get(1), LocalDateTime.of(2016, 3, 21, 9, 0));
        reversalService.reversePendingCancels("TEST");

        // 1원씩 취소: 둘 다 0.5원 → 0원, 끝전 1원은 비율이 같아 코드가 작은 d1. 두 번째는 d1 남은 사용액 0이라 복원 없음
        assertThat(count("SELECT COUNT(*) FROM journal_entry WHERE original_entry_id = ?", entryId)).isEqualTo(2);
        assertThat(budget(d1, "201603")).endsWith(":0");
        assertThat(budget(d2, "201603")).endsWith(":1");
        assertThat(count("SELECT COUNT(*) FROM budget_usage WHERE claim_id = ? AND usage_type = 'RESTORE'",
                claim.claimId())).isEqualTo(1);
        assertInvariant(d1, "201603");
        assertInvariant(d2, "201603");

        // [보호 장치 제거] 상한 없이 한 번 더 되돌리면 사용액 ≥ 0 CHECK가 거부
        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status ->
                budgetUsageMapper.addUsedAmount(d1, "201603", new BigDecimal("-1"), "TEST")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("CK_DEPARTMENT_BUDGET_USED_AMOUNT");
    }

    @Test
    @DisplayName("반대 분개 때 예산 행을 2초 안에 못 잠그면 반대 분개까지 롤백하고 대기로 센다. 다음 주기에 반대 분개와 복원이 함께 만들어진다")
    void reversalLockTimeoutRetriedNextCycle() throws Exception {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(LocalDateTime.of(2016, 6, 5, 9, 0), 11000, 10000, 1000));
        approve(claim);
        long cancelId = fixture.cancel(claim.cardTransactionIds().get(0), LocalDateTime.of(2016, 6, 20, 9, 0));

        try (Connection holder = DriverManager.getConnection(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD)) {
            holder.setAutoCommit(false);
            try (Statement statement = holder.createStatement()) {
                statement.execute("SELECT * FROM department_budget WHERE department_code = '" + claim.departmentCode()
                        + "' AND budget_month = '201606' FOR UPDATE");
            }

            ReversalResult blocked = reversalService.reversePendingCancels("TEST");

            assertThat(blocked.waitingCount()).isEqualTo(1);
            assertThat(blocked.createdCount()).isZero();
            holder.rollback();
        }
        // 반대 분개와 복원이 한 트랜잭션이라 둘 다 없음. 취소는 다음 주기 대상으로 남음
        assertThat(count("SELECT COUNT(*) FROM journal_entry WHERE reversal_card_transaction_id = ?", cancelId)).isZero();
        assertThat(budget(claim.departmentCode(), "201606")).endsWith(":10000");

        ReversalResult next = reversalService.reversePendingCancels("TEST");

        assertThat(next.createdCount()).isEqualTo(1);
        assertThat(usages(reversalIdOf(cancelId))).hasSize(1);
        assertThat(budget(claim.departmentCode(), "201606")).endsWith(":0");
        assertInvariant(claim.departmentCode(), "201606");
    }

    @Test
    @DisplayName("같은 취소를 두 수신 주기가 동시에 처리해도 반대 분개와 예산 복원은 한 번만")
    void concurrentReversalRestoresOnce() throws Exception {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(LocalDateTime.of(2016, 4, 5, 9, 0), 11000, 10000, 1000));
        approve(claim);
        fixture.cancel(claim.cardTransactionIds().get(0), LocalDateTime.of(2016, 4, 20, 9, 0));

        runConcurrently(2, i -> reversalService.reversePendingCancels("TEST"));

        assertThat(count("SELECT COUNT(*) FROM budget_usage WHERE claim_id = ? AND usage_type = 'RESTORE'",
                claim.claimId())).isEqualTo(1);
        assertThat(budget(claim.departmentCode(), "201604")).endsWith(":0");
        assertInvariant(claim.departmentCode(), "201604");
    }

    @Test
    @DisplayName("예산 통제 전에 승인된 전표(차감 기록 없음)가 취소되면 반대 분개만 만들고 예산은 그대로 둔다")
    void noRestoreWithoutUse() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(LocalDateTime.of(2016, 5, 5, 9, 0), 11000, 10000, 1000));
        long entryId = approve(claim).journalEntryId();
        // V10 전 승인 재현: 차감 기록과 사용액을 지움
        OWNER_JDBC.update("DELETE FROM budget_usage WHERE journal_entry_id = ?", entryId);
        fixture.budget(claim.departmentCode(), "201605", 50_000L);
        long cancelId = fixture.cancel(claim.cardTransactionIds().get(0), LocalDateTime.of(2016, 5, 20, 9, 0));

        reversalService.reversePendingCancels("TEST");

        assertThat(reversalIdOf(cancelId)).isPositive();
        assertThat(count("SELECT COUNT(*) FROM budget_usage WHERE claim_id = ?", claim.claimId())).isZero();
        assertThat(budget(claim.departmentCode(), "201605")).isEqualTo("50000:50000:0");
    }

    @Test
    @DisplayName("승인 트랜잭션 밖에서 차감을 부르면 잠그기 전에 거부한다")
    void deductOutsideTransactionRejected() {
        JournalEntry entry = new JournalEntry(1L, "JE", JournalEntry.NORMAL, null, "201512", 1L, null, null, null, "TEST");

        assertThatThrownBy(() -> budgetControlService.deduct(1L, entry, "TEST"))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    /**
     * 운영 코드에서 예산 행 잠금만 뺀 것. 잠그지 않고 읽은 잔액으로 판단하고, 읽은 값에서 뺀 금액으로 덮어씀.
     * 모두 읽을 때까지 기다려 읽기와 쓰기 사이 틈을 재현.
     */
    private String deductWithoutLock(String dept, String budgetMonth, long amount, CyclicBarrier allRead) {
        return transactionTemplate.execute(status -> {
            Map<String, Object> row = appJdbc.queryForMap("SELECT balance_amount, used_amount FROM department_budget "
                    + "WHERE department_code = ? AND budget_month = ?", dept, budgetMonth);
            long balance = ((Number) row.get("BALANCE_AMOUNT")).longValue();
            long used = ((Number) row.get("USED_AMOUNT")).longValue();
            await(allRead);
            if (balance < amount) {
                throw new BusinessException(ErrorCode.BUDGET_INSUFFICIENT);
            }
            appJdbc.update("UPDATE department_budget SET balance_amount = ?, used_amount = ? "
                    + "WHERE department_code = ? AND budget_month = ?", balance - amount, used + amount, dept, budgetMonth);
            return "APPROVED";
        });
    }

    /**
     * 승인의 예산 차감만 떼어 낸 경로. 부서마다 1천원. lockOrder대로 잠그고 첫 잠금 뒤 20ms 쉼.
     */
    private String deductInTestPath(String budgetMonth, List<String> lockOrder) {
        transactionTemplate.executeWithoutResult(status -> {
            budgetTransferMapper.selectForUpdate(lockOrder.get(0), budgetMonth);
            sleep(20);
            budgetTransferMapper.selectForUpdate(lockOrder.get(1), budgetMonth);
            lockOrder.forEach(dept -> budgetUsageMapper.addUsedAmount(dept, budgetMonth, new BigDecimal("1000"), "TEST"));
        });
        return "DEDUCTED";
    }

    /**
     * 예산 이동 운영 코드와 같은 순서(부서 코드 오름차순). A→B 1만, 첫 잠금 뒤 20ms 쉼.
     */
    private String transferInTestPath(String budgetMonth, String a, String b) {
        BigDecimal amount = new BigDecimal("10000");
        transactionTemplate.executeWithoutResult(status -> {
            budgetTransferMapper.selectForUpdate(a, budgetMonth);
            sleep(20);
            budgetTransferMapper.selectForUpdate(b, budgetMonth);
            budgetTransferMapper.addBalance(a, budgetMonth, amount.negate(), "TEST");
            budgetTransferMapper.addBalance(b, budgetMonth, amount, "TEST");
            budgetTransferMapper.insertBudgetTransfer(budgetTransferMapper.nextBudgetTransferId(), budgetMonth, a, b,
                    amount, LocalDateTime.of(2026, 12, 8, 10, 0), "TEST");
        });
        return "MOVED";
    }

    /**
     * 부서 코드 오름차순으로 돌려줌. 코드가 "A" + 시퀀스라 자릿수가 바뀌면(A999, A1000) 만든 순서와 문자열 순서가 다름.
     */
    private List<String> departments(int n) {
        List<String> codes = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            codes.add(fixture.newDepartment());
        }
        codes.sort(null);
        return codes;
    }

    private ClaimDecisionResult approve(SubmittedClaim claim) {
        return approvalService.approve(claim.claimId(), claim.approverId(), claim.approverLoginId());
    }

    private Object transfer(FinanceMember finance, String month, String from, String to, long amount) {
        BudgetTransferRequest body = new BudgetTransferRequest(month, from, to, BigDecimal.valueOf(amount));
        return budgetTransferService.transfer(new IdempotencyRequest(finance.memberId(), finance.loginId(),
                UUID.randomUUID().toString(), "POST", "/api/budget-transfers", body), body);
    }

    /**
     * 부서마다 예산액 + 받은 이동 − 보낸 이동 = 잔액 + 사용액, 사용액 = USE 합 − RESTORE 합.
     */
    private void assertInvariant(String dept, String budgetMonth) {
        assertBalanceEquation(dept, budgetMonth);
        long used = sum("SELECT used_amount FROM department_budget WHERE department_code = ? AND budget_month = ?",
                dept, budgetMonth);
        long usage = sum("SELECT NVL(SUM(CASE usage_type WHEN 'USE' THEN usage_amount ELSE -usage_amount END), 0) "
                + "FROM budget_usage WHERE department_code = ? AND budget_month = ?", dept, budgetMonth);
        assertThat(used).as(dept).isEqualTo(usage);
    }

    private void assertBalanceEquation(String dept, String budgetMonth) {
        Map<String, Object> row = appJdbc.queryForMap("SELECT budget_amount, balance_amount, used_amount "
                + "FROM department_budget WHERE department_code = ? AND budget_month = ?", dept, budgetMonth);
        long budgetAmount = ((Number) row.get("BUDGET_AMOUNT")).longValue();
        long balance = ((Number) row.get("BALANCE_AMOUNT")).longValue();
        long used = ((Number) row.get("USED_AMOUNT")).longValue();
        long received = sum("SELECT NVL(SUM(transfer_amount), 0) FROM budget_transfer WHERE to_department_code = ? "
                + "AND budget_month = ?", dept, budgetMonth);
        long sent = sum("SELECT NVL(SUM(transfer_amount), 0) FROM budget_transfer WHERE from_department_code = ? "
                + "AND budget_month = ?", dept, budgetMonth);
        assertThat(budgetAmount + received - sent).as(dept).isEqualTo(balance + used);
    }

    // 예산액:잔액:사용액
    private String budget(String dept, String budgetMonth) {
        return appJdbc.queryForObject("SELECT budget_amount || ':' || balance_amount || ':' || used_amount "
                + "FROM department_budget WHERE department_code = ? AND budget_month = ?", String.class, dept, budgetMonth);
    }

    private List<String> usages(long journalEntryId) {
        return appJdbc.query("SELECT department_code, budget_month, usage_type, usage_amount, claim_id, created_by "
                        + "FROM budget_usage WHERE journal_entry_id = ? ORDER BY department_code",
                (rs, i) -> rs.getString(1) + " " + rs.getString(2) + " " + rs.getString(3) + " " + rs.getLong(4) + " "
                        + rs.getLong(5) + " " + rs.getString(6),
                journalEntryId);
    }

    private long reversalIdOf(long cancelTransactionId) {
        return appJdbc.queryForObject("SELECT journal_entry_id FROM journal_entry WHERE reversal_card_transaction_id = ?",
                Long.class, cancelTransactionId);
    }

    private String claimStatus(SubmittedClaim claim) {
        return appJdbc.queryForObject("SELECT claim_status FROM expense_claim WHERE claim_id = ?", String.class,
                claim.claimId());
    }

    private long count(String sql, Object... args) {
        return appJdbc.queryForObject(sql, Long.class, args);
    }

    private long sum(String sql, Object... args) {
        return appJdbc.queryForObject(sql, Long.class, args);
    }

    private void insertClosingRun(String month, String status) {
        OWNER_JDBC.update("INSERT INTO closing_run (closing_run_id, closing_month, run_no, run_status, started_at, "
                + "created_by, updated_by) VALUES (seq_closing_run.NEXTVAL, ?, "
                + "(SELECT NVL(MAX(run_no), 0) + 1 FROM closing_run WHERE closing_month = ?), ?, SYSTIMESTAMP, ?, ?)",
                month, month, status, CREATED_BY, CREATED_BY);
    }

    private static Map<String, Integer> ordered(Object... deptAndRate) {
        Map<String, Integer> rates = new LinkedHashMap<>();
        for (int i = 0; i < deptAndRate.length; i += 2) {
            rates.put((String) deptAndRate[i], (Integer) deptAndRate[i + 1]);
        }
        return rates;
    }

    private static List<Object> runConcurrently(int n, Call call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        return call.run(index);
                    } catch (Exception e) {
                        return e;
                    }
                }));
            }
            ready.await(10, TimeUnit.SECONDS);
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get(120, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private static int oracleErrorCode(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sqlException) {
                return sqlException.getErrorCode();
            }
        }
        return -1;
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private interface Call {
        Object run(int index) throws Exception;
    }
}
