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
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import com.cardsettlement.auth.security.JwtTokenProvider;
import com.cardsettlement.budget.dto.BudgetTransferRequest;
import com.cardsettlement.budget.dto.BudgetTransferResponse;
import com.cardsettlement.budget.mapper.BudgetTransferMapper;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.idempotency.IdempotencyRequest;
import com.cardsettlement.support.OracleTestSupport;
import com.cardsettlement.support.TestClock;
import com.cardsettlement.support.TransferFixture;
import com.cardsettlement.support.TransferFixture.FinanceMember;

/**
 * 부서 간 예산 이동: 부서 코드 오름차순 잠금으로 A→B, B→A 동시 이동에도 교착 없이 합계 유지.
 * 테스트마다 새 부서 두 개와 2019년 다른 달을 써서 V7 예산 행에 기대지 않음.
 * 락 순서를 뺀 실험은 이동 경로를 테스트 안에서 다시 짜서 실제 Oracle, 실제 스레드로 돌림.
 */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class BudgetTransferTest extends OracleTestSupport {

    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);
    private static final String CREATED_BY = "TEST-BUD-002";
    private static final int ORA_DEADLOCK = 60;
    // Oracle 23ai는 FOR UPDATE WAIT 초과를 ORA-30006 대신 ORA-00054로 돌려줌. Spring은 둘 다 CannotAcquireLockException
    private static final List<Integer> ORA_WAIT_TIMEOUT = List.of(54, 30006);

    private final TransferFixture fixture = new TransferFixture(OWNER_JDBC, CREATED_BY);

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JwtTokenProvider jwtTokenProvider;

    @Autowired
    BudgetTransferService budgetTransferService;

    @Autowired
    BudgetTransferMapper budgetTransferMapper;

    @Autowired
    TransactionTemplate transactionTemplate;

    @Autowired
    JdbcTemplate appJdbc;

    @Autowired
    TestClock clock;

    private FinanceMember finance;

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2026-12-08T01:00:00Z"));
        finance = fixture.financeMember();
    }

    @AfterAll
    static void deleteCreatedData() throws InterruptedException {
        try {
            // budget_transfer는 앱 계정에 DELETE가 없어 스키마 계정으로 지움. 부서 FK 때문에 먼저
            OWNER_JDBC.update("DELETE FROM budget_transfer WHERE from_department_code IN "
                    + "(SELECT department_code FROM department WHERE created_by = ?)", CREATED_BY);
            OWNER_JDBC.update("DELETE FROM department_budget WHERE created_by = ?", CREATED_BY);
            new TransferFixture(OWNER_JDBC, CREATED_BY).deleteCreatedData();
        } finally {
            OWNER_DATA_SOURCE.destroy();
        }
    }

    @Test
    @DisplayName("재무가 예산을 옮기면 201과 이동 후 잔액. 예산액은 그대로이고 이력 1건. 같은 키로 다시 보내면 같은 응답이고 다시 옮기지 않는다")
    void transferApiAndReplay() throws Exception {
        Pair pair = pair("201901", 3_000_000L, 1_000_000L);
        String key = UUID.randomUUID().toString();

        MvcResult first = transferApi(key, "2019-01", pair.a(), pair.b(), "200000")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fromBalanceAmount").value(2_800_000))
                .andExpect(jsonPath("$.toBalanceAmount").value(1_200_000))
                .andReturn();
        String body = first.getResponse().getContentAsString();

        transferApi(key, "2019-01", pair.a(), pair.b(), "200000")
                .andExpect(status().isCreated())
                .andExpect(result -> assertThat(result.getResponse().getContentAsString()).isEqualTo(body));

        assertThat(balance(pair.a(), "201901")).isEqualTo(2_800_000L);
        assertThat(balance(pair.b(), "201901")).isEqualTo(1_200_000L);
        assertThat(budgetAmount(pair.a(), "201901")).isEqualTo(3_000_000L);
        assertThat(budgetAmount(pair.b(), "201901")).isEqualTo(1_000_000L);
        assertThat(appJdbc.queryForObject("SELECT COUNT(*) || ':' || MAX(transfer_amount) || ':' || MAX(created_by) "
                + "|| ':' || TO_CHAR(MAX(transferred_at), 'YYYY-MM-DD HH24:MI') FROM budget_transfer "
                + "WHERE budget_month = '201901' AND from_department_code = ?", String.class, pair.a()))
                .isEqualTo("1:200000:" + finance.loginId() + ":2026-12-08 10:00");
    }

    @Test
    @DisplayName("받는 부서가 보내는 부서보다 코드가 작아도(B→A) 같은 결과. 잠금 순서만 바뀌고 방향은 그대로")
    void transferToLowerCode() {
        Pair pair = pair("201902", 1_000_000L, 1_000_000L);

        BudgetTransferResponse response = (BudgetTransferResponse) transfer("2019-02", pair.b(), pair.a(), 300_000L)
                .getBody();

        assertThat(response.fromBalanceAmount()).isEqualByComparingTo("700000");
        assertThat(response.toBalanceAmount()).isEqualByComparingTo("1300000");
        assertThat(balance(pair.b(), "201902")).isEqualTo(700_000L);
        assertThat(balance(pair.a(), "201902")).isEqualTo(1_300_000L);
    }

    @Test
    @DisplayName("같은 부서, 금액 0 이하, 원 미만, 월 형식 오류, 멱등키 없음은 400. 예산과 멱등 기록이 바뀌지 않는다")
    void invalidRequests() throws Exception {
        Pair pair = pair("201903", 1_000_000L, 1_000_000L);

        expectInvalid(transferApi(UUID.randomUUID().toString(), "2019-03", pair.a(), pair.a(), "1000"), "toDepartmentCode");
        expectInvalid(transferApi(UUID.randomUUID().toString(), "2019-03", pair.a(), pair.b(), "0"), "amount");
        expectInvalid(transferApi(UUID.randomUUID().toString(), "2019-03", pair.a(), pair.b(), "-1000"), "amount");
        expectInvalid(transferApi(UUID.randomUUID().toString(), "2019-03", pair.a(), pair.b(), "1000.5"), "amount");
        expectInvalid(transferApi(UUID.randomUUID().toString(), "2019-13", pair.a(), pair.b(), "1000"), "month");
        expectInvalid(transferApi(UUID.randomUUID().toString(), "201903", pair.a(), pair.b(), "1000"), "month");
        expectInvalid(mockMvc.perform(post("/api/budget-transfers")
                .header("Authorization", bearer(finance.memberId()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json("2019-03", pair.a(), pair.b(), "1000"))), "Idempotency-Key");

        assertThat(balance(pair.a(), "201903")).isEqualTo(1_000_000L);
        assertThat(balance(pair.b(), "201903")).isEqualTo(1_000_000L);
        assertThat(transferCount("201903", pair)).isZero();
        assertThat(idempotencyRecordCount(finance.memberId())).isZero();
    }

    @Test
    @DisplayName("그 달 예산 행이 없으면 404 BUDGET_NOT_FOUND, 보내는 부서 잔액보다 많으면 409 BUDGET_INSUFFICIENT. 기록이 남지 않아 같은 키로 다시 보낼 수 있다")
    void notFoundAndInsufficient() throws Exception {
        Pair pair = pair("201904", 500_000L, 1_000_000L);

        transferApi(UUID.randomUUID().toString(), "2019-05", pair.a(), pair.b(), "1000")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BUDGET_NOT_FOUND"));

        String key = UUID.randomUUID().toString();
        transferApi(key, "2019-04", pair.a(), pair.b(), "500001")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BUDGET_INSUFFICIENT"))
                .andExpect(jsonPath("$.message").value("예산 잔액이 부족합니다."));
        assertThat(balance(pair.a(), "201904")).isEqualTo(500_000L);
        assertThat(idempotencyRecordCount(finance.memberId())).isZero();

        // 잔액과 같은 금액은 이동 가능. 잔액 0까지
        transferApi(UUID.randomUUID().toString(), "2019-04", pair.b(), pair.a(), "1")
                .andExpect(status().isCreated());
        transferApi(key, "2019-04", pair.a(), pair.b(), "500001")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fromBalanceAmount").value(0))
                .andExpect(jsonPath("$.toBalanceAmount").value(1_500_000));
    }

    @Test
    @DisplayName("재무가 아니면 403 FORBIDDEN이고 예산이 바뀌지 않는다")
    void nonFinanceForbidden() throws Exception {
        Pair pair = pair("201905", 1_000_000L, 1_000_000L);
        Long employeeId = appJdbc.queryForObject("SELECT member_id FROM member WHERE login_id = 'kim.employee'",
                Long.class);

        mockMvc.perform(post("/api/budget-transfers")
                        .header("Authorization", bearer(employeeId))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("2019-05", pair.a(), pair.b(), "1000")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(balance(pair.a(), "201905")).isEqualTo(1_000_000L);
    }

    @Test
    @DisplayName("[11장] A→B 25건과 B→A 25건을 동시에 보내면 50건 모두 201. 교착 없음, 두 부서 잔액 합계와 '예산액 + 받은 이동 − 보낸 이동 = 잔액' 유지")
    void concurrentOppositeTransfersWithoutDeadlock() throws Exception {
        Pair pair = pair("201906", 1_000_000L, 1_000_000L);

        List<Object> results = runConcurrently(50, i -> i % 2 == 0
                ? transfer("2019-06", pair.a(), pair.b(), 10_000L)
                : transfer("2019-06", pair.b(), pair.a(), 7_000L));

        assertThat(results).allSatisfy(result -> assertThat(result).isInstanceOfSatisfying(ResponseEntity.class,
                response -> assertThat(response.getStatusCode().value()).isEqualTo(201)));
        // A: 100만 − 1만 × 25 + 7천 × 25 = 92만 5천, B: 107만 5천
        assertThat(balance(pair.a(), "201906")).isEqualTo(925_000L);
        assertThat(balance(pair.b(), "201906")).isEqualTo(1_075_000L);
        assertThat(balance(pair.a(), "201906") + balance(pair.b(), "201906")).isEqualTo(2_000_000L);
        assertThat(transferCount("201906", pair)).isEqualTo(50);
        assertInvariant(pair, "201906");
    }

    @Test
    @DisplayName("잔액 100만에서 30만씩 10건을 동시에 보내면 3건만 201, 7건은 409 BUDGET_INSUFFICIENT. 잔액은 10만이고 음수가 되지 않는다")
    void concurrentTransfersSpendBalanceOnce() throws Exception {
        Pair pair = pair("201907", 1_000_000L, 0L);

        List<Object> results = runConcurrently(10, i -> transfer("2019-07", pair.a(), pair.b(), 300_000L));

        assertThat(results).filteredOn(ResponseEntity.class::isInstance).hasSize(3);
        assertThat(results).filteredOn(BusinessException.class::isInstance).hasSize(7)
                .allSatisfy(e -> assertThat(((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.BUDGET_INSUFFICIENT));
        assertThat(balance(pair.a(), "201907")).isEqualTo(100_000L);
        assertThat(balance(pair.b(), "201907")).isEqualTo(900_000L);
        assertThat(transferCount("201907", pair)).isEqualTo(3);
        assertInvariant(pair, "201907");
    }

    @Test
    @DisplayName("다른 처리가 받는 부서 예산 행을 2초 넘게 잡고 있으면 409 LOCK_TIMEOUT과 경고 로그. 보내는 부서도 롤백되고, 풀린 뒤 같은 키로 다시 보내면 201")
    void lockTimeout(CapturedOutput output) throws Exception {
        Pair pair = pair("201908", 1_000_000L, 1_000_000L);
        String key = UUID.randomUUID().toString();

        try (Connection holder = DriverManager.getConnection(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD)) {
            holder.setAutoCommit(false);
            try (Statement statement = holder.createStatement()) {
                statement.execute("SELECT * FROM department_budget WHERE department_code = '" + pair.b()
                        + "' AND budget_month = '201908' FOR UPDATE");
            }

            long started = System.nanoTime();
            assertThatThrownBy(() -> transfer(key, "2019-08", pair.a(), pair.b(), 100_000L))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.LOCK_TIMEOUT));
            assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isGreaterThanOrEqualTo(1_900L);
            holder.rollback();
        }

        assertThat(output.getOut()).contains("예산 행 락 대기 초과 부서=" + pair.b() + " 예산월=201908");
        assertThat(balance(pair.a(), "201908")).isEqualTo(1_000_000L);
        assertThat(transferCount("201908", pair)).isZero();
        assertThat(idempotencyRecordCount(finance.memberId())).isZero();

        assertThat(transfer(key, "2019-08", pair.a(), pair.b(), 100_000L).getStatusCode().value()).isEqualTo(201);
        assertThat(balance(pair.a(), "201908")).isEqualTo(900_000L);
    }

    @Test
    @DisplayName("[보호 장치 제거] 락 순서를 빼고 보내는 부서부터 잠그면 A→B, B→A 동시 50건이 서로의 둘째 행을 기다리다 2초 락 대기 초과로 실패한다")
    void withoutLockOrderRequestsFail() throws Exception {
        Pair pair = pair("201909", 1_000_000L, 1_000_000L);

        List<Object> results = runOpposite50InTestPath(pair, "201909", false);

        List<Integer> oracleErrors = results.stream().filter(Exception.class::isInstance)
                .map(e -> oracleErrorCode((Exception) e)).toList();
        System.out.printf("락 순서 없음: 성공 %d, 락 대기 초과 %d, ORA-00060 %d, 기타 %d%n",
                results.size() - oracleErrors.size(),
                oracleErrors.stream().filter(ORA_WAIT_TIMEOUT::contains).count(),
                oracleErrors.stream().filter(code -> code == ORA_DEADLOCK).count(),
                oracleErrors.stream().filter(code -> !ORA_WAIT_TIMEOUT.contains(code) && code != ORA_DEADLOCK).count());
        // WAIT 2가 Oracle 교착 감지보다 먼저 끝나 교착이 ORA-00060이 아니라 락 대기 초과로 드러남
        assertThat(oracleErrors).isNotEmpty().allMatch(ORA_WAIT_TIMEOUT::contains);
        // 실패한 요청은 통째로 롤백. 돈은 맞지만 요청이 실패함
        assertThat(balance(pair.a(), "201909") + balance(pair.b(), "201909")).isEqualTo(2_000_000L);
        assertThat(transferCount("201909", pair)).isEqualTo(results.size() - oracleErrors.size());
        assertInvariant(pair, "201909");
    }

    @Test
    @DisplayName("[보호 장치 제거] 락 순서와 대기 제한을 모두 빼면 A→B, B→A 두 건이 서로를 기다려 Oracle이 한쪽을 ORA-00060 교착으로 끊는다")
    void withoutLockOrderAndWaitLimitDeadlock() throws Exception {
        Pair pair = pair("201912", 1_000_000L, 1_000_000L);
        CyclicBarrier bothLockedFirst = new CyclicBarrier(2);

        List<Object> results = runConcurrently(2, i -> {
            String from = i == 0 ? pair.a() : pair.b();
            String to = i == 0 ? pair.b() : pair.a();
            transactionTemplate.executeWithoutResult(status -> {
                lockWithoutWaitLimit(from, "201912");
                await(bothLockedFirst);
                lockWithoutWaitLimit(to, "201912");
                budgetTransferMapper.addBalance(from, "201912", new BigDecimal("-10000"), finance.loginId());
                budgetTransferMapper.addBalance(to, "201912", new BigDecimal("10000"), finance.loginId());
            });
            return "MOVED";
        });

        assertThat(results).filteredOn(Exception.class::isInstance).hasSize(1)
                .allSatisfy(e -> assertThat(oracleErrorCode((Exception) e)).isEqualTo(ORA_DEADLOCK));
        assertThat(results).filteredOn("MOVED"::equals).hasSize(1);
        assertThat(balance(pair.a(), "201912") + balance(pair.b(), "201912")).isEqualTo(2_000_000L);
    }

    @Test
    @DisplayName("같은 실험에서 부서 코드 오름차순으로 잠그면 첫 잠금과 둘째 잠금 사이를 벌려도 50건 모두 성공한다")
    void withLockOrderSamePathSucceeds() throws Exception {
        Pair pair = pair("201910", 1_000_000L, 1_000_000L);

        List<Object> results = runOpposite50InTestPath(pair, "201910", true);

        assertThat(results).noneMatch(Exception.class::isInstance);
        assertThat(balance(pair.a(), "201910")).isEqualTo(925_000L);
        assertThat(balance(pair.b(), "201910")).isEqualTo(1_075_000L);
        assertThat(transferCount("201910", pair)).isEqualTo(50);
        assertInvariant(pair, "201910");
    }

    @Test
    @DisplayName("트랜잭션 밖에서 이동을 부르면 잠그기 전에 거부하고 예산과 이력이 바뀌지 않는다")
    void moveOutsideTransactionRejected() {
        Pair pair = pair("201801", 1_000_000L, 1_000_000L);
        BudgetTransferRequest body = new BudgetTransferRequest("2018-01", pair.a(), pair.b(), new BigDecimal("10000"));

        assertThatThrownBy(() -> budgetTransferService.move(body, finance.loginId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("트랜잭션 안에서만");

        assertThat(balance(pair.a(), "201801")).isEqualTo(1_000_000L);
        assertThat(transferCount("201801", pair)).isZero();
    }

    @Test
    @DisplayName("[보호 장치 제거] 앱의 잔액 검사를 건너뛰고 잔액보다 많이 빼도 CHECK(잔액 ≥ 0)가 거부한다")
    void checkConstraintRejectsNegativeBalance() {
        Pair pair = pair("201911", 100_000L, 0L);

        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status ->
                budgetTransferMapper.addBalance(pair.a(), "201911", new BigDecimal("-100001"), finance.loginId())))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("CK_DEPARTMENT_BUDGET_BALANCE_AMOUNT");

        assertThat(balance(pair.a(), "201911")).isEqualTo(100_000L);
    }

    /**
     * 짝수는 A→B 1만, 홀수는 B→A 7천. 첫 잠금 뒤 20ms 쉬어 두 방향이 첫 행을 하나씩 쥔 상태를 만듦.
     * sortLocks가 false면 운영 코드에서 정렬을 뺀 것(보내는 부서부터 잠금).
     */
    private List<Object> runOpposite50InTestPath(Pair pair, String budgetMonth, boolean sortLocks) throws Exception {
        return runConcurrently(50, i -> i % 2 == 0
                ? moveInTestPath(budgetMonth, pair.a(), pair.b(), 10_000L, sortLocks)
                : moveInTestPath(budgetMonth, pair.b(), pair.a(), 7_000L, sortLocks));
    }

    private String moveInTestPath(String budgetMonth, String from, String to, long amount, boolean sortLocks) {
        BigDecimal value = BigDecimal.valueOf(amount);
        transactionTemplate.executeWithoutResult(status -> {
            boolean fromFirst = !sortLocks || from.compareTo(to) < 0;
            budgetTransferMapper.selectForUpdate(fromFirst ? from : to, budgetMonth);
            sleep(20);
            budgetTransferMapper.selectForUpdate(fromFirst ? to : from, budgetMonth);
            budgetTransferMapper.addBalance(from, budgetMonth, value.negate(), finance.loginId());
            budgetTransferMapper.addBalance(to, budgetMonth, value, finance.loginId());
            budgetTransferMapper.insertBudgetTransfer(budgetTransferMapper.nextBudgetTransferId(), budgetMonth, from,
                    to, value, LocalDateTime.now(clock), finance.loginId());
        });
        return "MOVED";
    }

    private record Pair(String a, String b) {
    }

    /**
     * 새 부서 두 개(a < b)와 그 달 예산 행. 예산액 = 잔액으로 시작.
     */
    private Pair pair(String budgetMonth, long aBalance, long bBalance) {
        long id = OWNER_JDBC.queryForObject("SELECT seq_member.NEXTVAL FROM DUAL", Long.class);
        Pair pair = new Pair("BA" + id, "BB" + id);
        insertBudget(pair.a(), budgetMonth, aBalance);
        insertBudget(pair.b(), budgetMonth, bBalance);
        return pair;
    }

    private void insertBudget(String departmentCode, String budgetMonth, long amount) {
        OWNER_JDBC.update("INSERT INTO department (department_code, department_name, created_by, updated_by) "
                + "VALUES (?, '예산테스트부서', ?, ?)", departmentCode, CREATED_BY, CREATED_BY);
        OWNER_JDBC.update("INSERT INTO department_budget (department_code, budget_month, budget_amount, balance_amount, "
                + "created_by, updated_by) VALUES (?, ?, ?, ?, ?, ?)",
                departmentCode, budgetMonth, amount, amount, CREATED_BY, CREATED_BY);
    }

    private ResponseEntity<?> transfer(String month, String from, String to, long amount) {
        return transfer(UUID.randomUUID().toString(), month, from, to, amount);
    }

    private ResponseEntity<?> transfer(String key, String month, String from, String to, long amount) {
        BudgetTransferRequest body = new BudgetTransferRequest(month, from, to, BigDecimal.valueOf(amount));
        return budgetTransferService.transfer(new IdempotencyRequest(finance.memberId(), finance.loginId(), key, "POST",
                "/api/budget-transfers", body), body);
    }

    private ResultActions transferApi(String key, String month, String from, String to, String amount)
            throws Exception {
        return mockMvc.perform(post("/api/budget-transfers")
                .header("Authorization", bearer(finance.memberId()))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(month, from, to, amount)));
    }

    private static String json(String month, String from, String to, String amount) {
        return "{\"month\":\"" + month + "\",\"fromDepartmentCode\":\"" + from + "\",\"toDepartmentCode\":\"" + to
                + "\",\"amount\":" + amount + "}";
    }

    private String bearer(long memberId) {
        return "Bearer " + jwtTokenProvider.createToken(memberId);
    }

    private static void expectInvalid(ResultActions actions, String field) throws Exception {
        actions.andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value(field));
    }

    /**
     * 부서마다 예산액 + 받은 이동 − 보낸 이동 = 잔액. 사용액은 아직 없음(예산 통제 전).
     */
    private void assertInvariant(Pair pair, String budgetMonth) {
        for (String department : List.of(pair.a(), pair.b())) {
            long received = movedSum("to_department_code", department, budgetMonth);
            long sent = movedSum("from_department_code", department, budgetMonth);
            assertThat(budgetAmount(department, budgetMonth) + received - sent)
                    .as(department).isEqualTo(balance(department, budgetMonth));
        }
    }

    private long movedSum(String column, String department, String budgetMonth) {
        return appJdbc.queryForObject("SELECT NVL(SUM(transfer_amount), 0) FROM budget_transfer WHERE " + column
                + " = ? AND budget_month = ?", Long.class, department, budgetMonth);
    }

    private long balance(String department, String budgetMonth) {
        return appJdbc.queryForObject("SELECT balance_amount FROM department_budget WHERE department_code = ? "
                + "AND budget_month = ?", Long.class, department, budgetMonth);
    }

    private long budgetAmount(String department, String budgetMonth) {
        return appJdbc.queryForObject("SELECT budget_amount FROM department_budget WHERE department_code = ? "
                + "AND budget_month = ?", Long.class, department, budgetMonth);
    }

    private int transferCount(String budgetMonth, Pair pair) {
        return appJdbc.queryForObject("SELECT COUNT(*) FROM budget_transfer WHERE budget_month = ? "
                + "AND from_department_code IN (?, ?)", Integer.class, budgetMonth, pair.a(), pair.b());
    }

    private int idempotencyRecordCount(long memberId) {
        return appJdbc.queryForObject("SELECT COUNT(*) FROM idempotency_record WHERE member_id = ?", Integer.class,
                memberId);
    }

    private static int oracleErrorCode(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sqlException) {
                return sqlException.getErrorCode();
            }
        }
        return -1;
    }

    private void lockWithoutWaitLimit(String departmentCode, String budgetMonth) {
        appJdbc.queryForObject("SELECT balance_amount FROM department_budget WHERE department_code = ? "
                + "AND budget_month = ? FOR UPDATE", Long.class, departmentCode, budgetMonth);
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
        }
    }

    private interface Call {
        Object run(int index) throws Exception;
    }

    /**
     * 실제 스레드 n개를 한꺼번에 출발시킴. 결과는 반환값 또는 던진 예외.
     */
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
}
