package com.cardsettlement.ledger.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import com.cardsettlement.approval.dto.ClaimDecisionResult;
import com.cardsettlement.approval.service.ClaimApprovalService;
import com.cardsettlement.ledger.domain.PendingCancel;
import com.cardsettlement.ledger.dto.ReversalResult;
import com.cardsettlement.ledger.mapper.JournalEntryMapper;
import com.cardsettlement.support.ApprovalFixture;
import com.cardsettlement.support.ApprovalFixture.CardTx;
import com.cardsettlement.support.ApprovalFixture.SubmittedClaim;
import com.cardsettlement.support.OracleTestSupport;

class JournalReversalServiceTest extends OracleTestSupport {

    private static final LocalDateTime DEC_1 = LocalDateTime.of(2026, 12, 1, 12, 0);
    private static final LocalDateTime DEC_3 = LocalDateTime.of(2026, 12, 3, 9, 0);

    @Autowired
    JournalReversalService reversalService;

    @Autowired
    JournalEntryService journalEntryService;

    @Autowired
    ClaimApprovalService approvalService;

    @Autowired
    JournalEntryMapper journalEntryMapper;

    @Autowired
    JdbcTemplate appJdbc;

    @Autowired
    TransactionTemplate transactionTemplate;

    // 픽스처가 문장마다 새 연결을 열면 Oracle Free 리스너가 ORA-12516으로 연결을 거부함. 연결 하나를 계속 씀
    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);

    private static final String CREATED_BY = "TEST-P4";

    private final ApprovalFixture fixture = new ApprovalFixture(OWNER_JDBC, CREATED_BY);

    @AfterEach
    void deleteClosingRuns() {
        OWNER_JDBC.update("DELETE FROM closing_run WHERE created_by = 'TEST-P4'");
    }

    // 다른 테스트 클래스와 컨테이너를 같이 씀. 반대 분개까지 자식 테이블부터 지움
    @AfterAll
    static void deleteFixtureData() {
        try {
            new ApprovalFixture(OWNER_JDBC, CREATED_BY).deleteCreatedData();
        } finally {
            OWNER_DATA_SOURCE.destroy();
        }
    }

    @Test
    @DisplayName("결의의 카드 거래 하나가 취소되면 그 거래의 분개 줄만 차대를 뒤집은 반대 분개를 만들고 원 전표는 그대로 둔다")
    void reversesOnlyCanceledTransactionLines() {
        SubmittedClaim claim = fixture.submittedClaim(
                new CardTx(DEC_1, 11000, 10000, 1000),
                new CardTx(DEC_1.plusHours(1), 5500, 5000, 500));
        long originalEntryId = approve(claim).journalEntryId();
        long cancelId = fixture.cancel(claim.cardTransactionIds().get(0), DEC_3);

        reversalService.reversePendingCancels("TEST");

        List<Map<String, Object>> reversals = reversalsOf(cancelId);
        assertThat(reversals).hasSize(1);
        Map<String, Object> reversal = reversals.get(0);
        long reversalId = ((Number) reversal.get("JOURNAL_ENTRY_ID")).longValue();
        assertThat(reversal.get("ENTRY_TYPE")).isEqualTo("REVERSAL");
        assertThat(((Number) reversal.get("ORIGINAL_ENTRY_ID")).longValue()).isEqualTo(originalEntryId);
        assertThat(((Number) reversal.get("SOURCE_CLAIM_ID")).longValue()).isEqualTo(claim.claimId());
        assertThat(reversal.get("ACCOUNTING_MONTH")).isEqualTo("202612");
        assertThat((String) reversal.get("ENTRY_NO")).matches("JE20261208\\d{6}");

        String dept = claim.departmentCode();
        assertThat(lines(reversalId)).containsExactly(
                "1 811 C 10000 " + dept + " C01 " + cancelId,
                "2 135 C 1000 " + dept + " C01 " + cancelId,
                "3 253 D 11000 " + dept + " C01 " + cancelId);
        assertThat(balanceOf(reversalId)).isZero();
        assertThat(lines(originalEntryId)).hasSize(6);
        // 원 전표 + 반대 분개 = 취소되지 않은 거래만 남음
        assertThat(netByAccount(claim.claimId())).containsExactly("135 500", "253 -5500", "811 5000");
    }

    @Test
    @DisplayName("한 결의의 두 거래가 각각 취소되면 취소마다 반대 분개가 하나씩 생기고 결의의 차대 잔액은 모두 0이 된다")
    void eachCanceledTransactionGetsItsOwnReversal() {
        SubmittedClaim claim = fixture.submittedClaim(
                new CardTx(DEC_1, 11000, 10000, 1000),
                new CardTx(DEC_1.plusHours(1), 5000, 5000, 0));
        approve(claim);
        long cancel1 = fixture.cancel(claim.cardTransactionIds().get(0), DEC_3);
        reversalService.reversePendingCancels("TEST");
        long cancel2 = fixture.cancel(claim.cardTransactionIds().get(1), DEC_3.plusHours(1));
        reversalService.reversePendingCancels("TEST");

        assertThat(reversalsOf(cancel1)).hasSize(1);
        assertThat(reversalsOf(cancel2)).hasSize(1);
        long reversal2 = ((Number) reversalsOf(cancel2).get(0).get("JOURNAL_ENTRY_ID")).longValue();
        assertThat(lines(reversal2)).containsExactly(
                "1 811 C 5000 " + claim.departmentCode() + " C01 " + cancel2,
                "2 253 D 5000 " + claim.departmentCode() + " C01 " + cancel2);
        assertThat(netByAccount(claim.claimId())).containsExactly("135 0", "253 0", "811 0");
    }

    @Test
    @DisplayName("원 승인에 전표가 없으면(결재 대기) 반대 분개를 만들지 않는다")
    void noReversalWithoutJournalEntry() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(DEC_1, 11000, 10000, 1000));
        long cancelId = fixture.cancel(claim.cardTransactionIds().get(0), DEC_3);

        reversalService.reversePendingCancels("TEST");

        assertThat(reversalsOf(cancelId)).isEmpty();
        assertThat(appJdbc.queryForObject("SELECT COUNT(*) FROM journal_entry WHERE source_claim_id = ?",
                Integer.class, claim.claimId())).isZero();
    }

    @Test
    @DisplayName("다음 수신 주기에 다시 돌려도 이미 만든 반대 분개는 다시 만들지 않는다")
    void runningAgainCreatesNothing() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(DEC_1, 11000, 10000, 1000));
        approve(claim);
        long cancelId = fixture.cancel(claim.cardTransactionIds().get(0), DEC_3);
        reversalService.reversePendingCancels("TEST");

        reversalService.reversePendingCancels("TEST");
        reversalService.reversePendingCancels("TEST");

        assertThat(reversalsOf(cancelId)).hasSize(1);
    }

    @Test
    @DisplayName("취소 거래월이 확정됐으면 원 전표는 그대로 두고 반대 분개를 다음 열린 달에 넣는다")
    void confirmedMonthMovesReversalToNextOpenMonth() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(LocalDateTime.of(2025, 7, 10, 12, 0), 11000, 10000, 1000));
        long originalEntryId = approve(claim).journalEntryId();
        insertClosingRun("202507", "CONFIRMED");
        long cancelId = fixture.cancel(claim.cardTransactionIds().get(0), LocalDateTime.of(2025, 7, 20, 9, 0));

        reversalService.reversePendingCancels("TEST");

        assertThat(accountingMonth(originalEntryId)).isEqualTo("202507");
        assertThat(reversalsOf(cancelId)).extracting(r -> r.get("ACCOUNTING_MONTH")).containsExactly("202508");
    }

    @Test
    @DisplayName("취소 거래월이 마감 중이면 이번 주기에는 건너뛰고, 마감이 확정된 뒤 주기에 다음 열린 달로 만든다")
    void closingMonthWaitsForNextCycle() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(LocalDateTime.of(2025, 9, 10, 12, 0), 11000, 10000, 1000));
        approve(claim);
        insertClosingRun("202509", "CLOSING");
        long cancelId = fixture.cancel(claim.cardTransactionIds().get(0), LocalDateTime.of(2025, 9, 20, 9, 0));

        ReversalResult duringClosing = reversalService.reversePendingCancels("TEST");

        assertThat(duringClosing.waitingCount()).isGreaterThanOrEqualTo(1);
        assertThat(reversalsOf(cancelId)).isEmpty();

        OWNER_JDBC.update("UPDATE closing_run SET run_status = 'CONFIRMED' WHERE closing_month = '202509' AND created_by = 'TEST-P4'");
        reversalService.reversePendingCancels("TEST");

        assertThat(reversalsOf(cancelId)).extracting(r -> r.get("ACCOUNTING_MONTH")).containsExactly("202510");
    }

    @Test
    @DisplayName("취소 금액이 원 승인 금액과 다르면(부분 취소) 반대 분개를 만들지 않고 실패로 남긴다")
    void partialCancelIsHeld() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(DEC_1, 11000, 10000, 1000));
        approve(claim);
        long cancelId = fixture.partialCancel(claim.cardTransactionIds().get(0), new CardTx(DEC_3, 5500, 5000, 500));
        try {
            ReversalResult result = reversalService.reversePendingCancels("TEST");

            assertThat(result.failedCount()).isGreaterThanOrEqualTo(1);
            assertThat(reversalsOf(cancelId)).isEmpty();
        } finally {
            // 남겨 두면 다른 테스트의 주기마다 실패 건으로 잡힘
            OWNER_JDBC.update("DELETE FROM card_transaction WHERE card_transaction_id = ?", cancelId);
        }
    }

    @Test
    @DisplayName("같은 취소로 반대 분개 생성이 10번 동시에 돌아도 반대 분개는 1건이다")
    void concurrentRunsCreateOneReversal() throws Exception {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(DEC_1, 11000, 10000, 1000));
        approve(claim);
        long cancelId = fixture.cancel(claim.cardTransactionIds().get(0), DEC_3);
        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ReversalResult>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return reversalService.reversePendingCancels("TEST");
                }));
            }
            start.countDown();
            int created = 0;
            for (Future<ReversalResult> future : futures) {
                created += future.get(60, TimeUnit.SECONDS).createdCount();
            }

            assertThat(created).isEqualTo(1);
            assertThat(reversalsOf(cancelId)).hasSize(1);
            assertThat(netByAccount(claim.claimId())).containsExactly("135 0", "253 0", "811 0");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("두 수신이 같은 취소를 동시에 '반대 분개 없음'으로 읽어도 (원 전표, 취소 거래) UNIQUE가 두 번째를 막는다")
    void uniqueKeyStopsSecondReversal() throws Exception {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(DEC_1, 11000, 10000, 1000));
        approve(claim);
        long cancelId = fixture.cancel(claim.cardTransactionIds().get(0), DEC_3);

        List<Throwable> errors = reverseTwiceAfterBothRead(cancelId);

        assertThat(errors).hasSize(1);
        assertThat(errors.get(0)).isInstanceOf(DuplicateKeyException.class);
        assertThat(reversalsOf(cancelId)).hasSize(1);
    }

    @Test
    @DisplayName("(원 전표, 취소 거래) UNIQUE를 빼면 같은 취소의 반대 분개가 2건 생겨 미지급금이 두 번 줄어든다 (보호 장치를 뺀 경우)")
    void withoutUniqueKeyTwoReversalsAreCreated() throws Exception {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(DEC_1, 11000, 10000, 1000));
        approve(claim);
        long cancelId = fixture.cancel(claim.cardTransactionIds().get(0), DEC_3);
        OWNER_JDBC.execute("ALTER TABLE journal_entry DROP CONSTRAINT uk_journal_entry_2");
        try {
            List<Throwable> errors = reverseTwiceAfterBothRead(cancelId);

            assertThat(errors).isEmpty();
            assertThat(reversalsOf(cancelId)).hasSize(2);
            assertThat(netByAccount(claim.claimId())).containsExactly("135 -1000", "253 11000", "811 -10000");
        } finally {
            // 지우지 않으면 UNIQUE를 다시 만들 수 없고, 취소가 남으면 다른 테스트 주기에서 다시 잡힘
            OWNER_JDBC.update("DELETE FROM outbox_message WHERE journal_entry_id IN "
                    + "(SELECT journal_entry_id FROM journal_entry WHERE reversal_card_transaction_id = ?)", cancelId);
            OWNER_JDBC.update("DELETE FROM journal_line WHERE journal_entry_id IN "
                    + "(SELECT journal_entry_id FROM journal_entry WHERE reversal_card_transaction_id = ?)", cancelId);
            OWNER_JDBC.update("DELETE FROM journal_entry WHERE reversal_card_transaction_id = ?", cancelId);
            OWNER_JDBC.update("DELETE FROM card_transaction WHERE card_transaction_id = ?", cancelId);
            OWNER_JDBC.execute("ALTER TABLE journal_entry ADD CONSTRAINT uk_journal_entry_2 "
                    + "UNIQUE (original_entry_id, reversal_card_transaction_id)");
        }
    }

    // 두 트랜잭션이 모두 '반대 분개 없음'을 읽은 뒤에 만들도록 맞춤. 조회와 INSERT 사이 틈을 재현
    private List<Throwable> reverseTwiceAfterBothRead(long cancelId) throws Exception {
        CyclicBarrier bothRead = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<?>> futures = List.of(
                    pool.submit(() -> reverseAfterRead(cancelId, bothRead)),
                    pool.submit(() -> reverseAfterRead(cancelId, bothRead)));
            List<Throwable> errors = new ArrayList<>();
            for (Future<?> future : futures) {
                try {
                    future.get(60, TimeUnit.SECONDS);
                } catch (ExecutionException e) {
                    errors.add(e.getCause());
                }
            }
            return errors;
        } finally {
            pool.shutdownNow();
        }
    }

    private void reverseAfterRead(long cancelId, CyclicBarrier bothRead) {
        transactionTemplate.executeWithoutResult(status -> {
            PendingCancel cancel = journalEntryMapper.selectPendingCancels().stream()
                    .filter(c -> c.cancelTransactionId() == cancelId)
                    .findFirst()
                    .orElseThrow();
            try {
                bothRead.await(30, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            journalEntryService.createReversal(cancel, "TEST");
        });
    }

    private ClaimDecisionResult approve(SubmittedClaim claim) {
        return approvalService.approve(claim.claimId(), claim.approverId(), claim.approverLoginId());
    }

    private void insertClosingRun(String month, String status) {
        OWNER_JDBC.update("INSERT INTO closing_run (closing_run_id, closing_month, run_no, run_status, started_at, "
                + "created_by, updated_by) VALUES (seq_closing_run.NEXTVAL, ?, "
                + "(SELECT NVL(MAX(run_no), 0) + 1 FROM closing_run WHERE closing_month = ?), ?, SYSTIMESTAMP, 'TEST-P4', 'TEST-P4')",
                month, month, status);
    }

    private List<Map<String, Object>> reversalsOf(long cancelTransactionId) {
        return appJdbc.queryForList("SELECT journal_entry_id, entry_no, entry_type, accounting_month, source_claim_id, "
                + "original_entry_id FROM journal_entry WHERE reversal_card_transaction_id = ? ORDER BY journal_entry_id",
                cancelTransactionId);
    }

    private List<String> lines(long journalEntryId) {
        return appJdbc.query(
                "SELECT line_no, account_code, debit_credit_type, amount, department_code, card_company_code, card_transaction_id "
                        + "FROM journal_line WHERE journal_entry_id = ? ORDER BY line_no",
                (rs, i) -> rs.getInt(1) + " " + rs.getString(2) + " " + rs.getString(3) + " " + rs.getLong(4) + " "
                        + rs.getString(5) + " " + rs.getString(6) + " " + rs.getLong(7),
                journalEntryId);
    }

    // 결의의 정상 전표와 반대 분개를 합친 계정별 잔액(차변 +, 대변 −)
    private List<String> netByAccount(long claimId) {
        return appJdbc.query("SELECT l.account_code, SUM(CASE WHEN l.debit_credit_type = 'D' THEN l.amount ELSE -l.amount END) "
                        + "FROM journal_line l JOIN journal_entry e ON e.journal_entry_id = l.journal_entry_id "
                        + "WHERE e.source_claim_id = ? GROUP BY l.account_code ORDER BY l.account_code",
                (rs, i) -> rs.getString(1) + " " + rs.getLong(2), claimId);
    }

    private long balanceOf(long journalEntryId) {
        return appJdbc.queryForObject("SELECT SUM(CASE WHEN debit_credit_type = 'D' THEN amount ELSE -amount END) "
                + "FROM journal_line WHERE journal_entry_id = ?", Long.class, journalEntryId);
    }

    private String accountingMonth(long journalEntryId) {
        return appJdbc.queryForObject("SELECT accounting_month FROM journal_entry WHERE journal_entry_id = ?",
                String.class, journalEntryId);
    }
}
