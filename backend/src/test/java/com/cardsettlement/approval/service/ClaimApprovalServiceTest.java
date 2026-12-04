package com.cardsettlement.approval.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

import com.cardsettlement.approval.domain.ClaimItem;
import com.cardsettlement.approval.dto.ClaimDecisionResult;
import com.cardsettlement.approval.mapper.ClaimApprovalMapper;
import com.cardsettlement.approval.service.ApprovalFixture.CardTx;
import com.cardsettlement.approval.service.ApprovalFixture.SubmittedClaim;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.ledger.service.JournalEntryService;
import com.cardsettlement.support.OracleTestSupport;

class ClaimApprovalServiceTest extends OracleTestSupport {

    private static final LocalDateTime DEC_1 = LocalDateTime.of(2026, 12, 1, 12, 0);

    @Autowired
    ClaimApprovalService approvalService;

    @Autowired
    JournalEntryService journalEntryService;

    @Autowired
    ClaimApprovalMapper claimApprovalMapper;

    @Autowired
    JdbcTemplate appJdbc;

    @Autowired
    TransactionTemplate transactionTemplate;

    // 픽스처가 문장마다 새 연결을 열면 Oracle Free 리스너가 ORA-12516으로 연결을 거부함. 연결 하나를 계속 씀
    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);

    private final ApprovalFixture fixture = new ApprovalFixture(OWNER_JDBC);

    @AfterEach
    void deleteClosingRuns() {
        OWNER_JDBC.update("DELETE FROM closing_run WHERE created_by = 'TEST-P3'");
    }

    // 컨테이너를 다른 테스트 클래스와 같이 씀. 남겨 두면 카드 내역 테스트의 card_transaction 삭제가 FK에 걸림. 자식부터 지움
    @AfterAll
    static void deleteFixtureData() {
        String claims = "SELECT claim_id FROM expense_claim WHERE created_by = 'TEST-P3'";
        try {
            OWNER_JDBC.update("DELETE FROM journal_line WHERE journal_entry_id IN "
                    + "(SELECT journal_entry_id FROM journal_entry WHERE source_claim_id IN (" + claims + "))");
            OWNER_JDBC.update("DELETE FROM journal_entry WHERE source_claim_id IN (" + claims + ")");
            OWNER_JDBC.update("DELETE FROM approval_history WHERE claim_id IN (" + claims + ")");
            OWNER_JDBC.update("DELETE FROM expense_claim_item WHERE claim_id IN (" + claims + ")");
            OWNER_JDBC.update("DELETE FROM expense_claim_allocation WHERE claim_id IN (" + claims + ")");
            OWNER_JDBC.update("DELETE FROM expense_claim WHERE created_by = 'TEST-P3'");
            OWNER_JDBC.update("DELETE FROM card_transaction WHERE created_by = 'TEST-P3'");
            OWNER_JDBC.update("DELETE FROM corporate_card WHERE created_by = 'TEST-P3'");
            OWNER_JDBC.update("DELETE FROM member WHERE created_by = 'TEST-P3'");
            OWNER_JDBC.update("DELETE FROM department WHERE created_by = 'TEST-P3'");
        } finally {
            OWNER_DATA_SOURCE.destroy();
        }
    }

    @Test
    @DisplayName("승인하면 카드 거래마다 차변 비용·부가세대급금, 대변 미지급금 분개를 만들고 차대 합계가 같다")
    void approveCreatesBalancedJournalEntry() {
        SubmittedClaim claim = fixture.submittedClaim(
                new CardTx(DEC_1, 11000, 10000, 1000),
                new CardTx(DEC_1.plusHours(1), 5000, 5000, 0));
        long tx1 = claim.cardTransactionIds().get(0);
        long tx2 = claim.cardTransactionIds().get(1);

        ClaimDecisionResult result = approvalService.approve(claim.claimId(), claim.approverId(), claim.approverLoginId());

        assertThat(result.claimStatus()).isEqualTo("APPROVED");
        assertThat(result.entryNo()).matches("JE20261208\\d{6}");
        Map<String, Object> entry = appJdbc.queryForMap(
                "SELECT entry_no, entry_type, accounting_month, source_claim_id FROM journal_entry WHERE journal_entry_id = ?",
                result.journalEntryId());
        assertThat(entry.get("ENTRY_NO")).isEqualTo(result.entryNo());
        assertThat(entry.get("ENTRY_TYPE")).isEqualTo("NORMAL");
        assertThat(entry.get("ACCOUNTING_MONTH")).isEqualTo("202612");

        List<String> lines = appJdbc.query(
                "SELECT line_no, account_code, debit_credit_type, amount, department_code, card_company_code, card_transaction_id "
                        + "FROM journal_line WHERE journal_entry_id = ? ORDER BY line_no",
                (rs, i) -> rs.getInt(1) + " " + rs.getString(2) + " " + rs.getString(3) + " " + rs.getLong(4) + " "
                        + rs.getString(5) + " " + rs.getString(6) + " " + rs.getLong(7),
                result.journalEntryId());
        String dept = claim.departmentCode();
        assertThat(lines).containsExactly(
                "1 811 D 10000 " + dept + " C01 " + tx1,
                "2 135 D 1000 " + dept + " C01 " + tx1,
                "3 253 C 11000 " + dept + " C01 " + tx1,
                "4 811 D 5000 " + dept + " C01 " + tx2,
                "5 253 C 5000 " + dept + " C01 " + tx2);
        assertThat(balanceOf(result.journalEntryId())).isZero();

        assertThat(claimStatus(claim.claimId())).isEqualTo("APPROVED");
        assertThat(historyCount(claim.claimId(), "APPROVE")).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 결의를 10개 요청이 동시에 승인해도 전표는 1건, 나머지는 409 CLAIM_NOT_SUBMITTED")
    void concurrentApprovalsCreateOneJournalEntry() throws Exception {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(DEC_1, 11000, 10000, 1000));
        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ClaimDecisionResult>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return approvalService.approve(claim.claimId(), claim.approverId(), claim.approverLoginId());
                }));
            }
            start.countDown();

            int succeeded = 0;
            List<ErrorCode> rejected = new ArrayList<>();
            for (Future<ClaimDecisionResult> future : futures) {
                try {
                    future.get(60, TimeUnit.SECONDS);
                    succeeded++;
                } catch (ExecutionException e) {
                    rejected.add(((BusinessException) e.getCause()).getErrorCode());
                }
            }

            assertThat(succeeded).isEqualTo(1);
            assertThat(rejected).hasSize(threads - 1).containsOnly(ErrorCode.CLAIM_NOT_SUBMITTED);
            assertThat(entryCount(claim.claimId())).isEqualTo(1);
            assertThat(historyCount(claim.claimId(), "APPROVE")).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("결의 행 잠금을 빼면 두 요청이 모두 SUBMITTED를 읽고 진행한다. 결의당 전표 UNIQUE가 두 번째 전표를 막는다")
    void withoutRowLockSecondEntryIsStoppedByUniqueIndex() throws Exception {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(DEC_1, 11000, 10000, 1000));

        List<Throwable> errors = approveTwiceWithoutRowLock(claim);

        assertThat(errors).hasSize(1);
        assertThat(errors.get(0)).isInstanceOf(DuplicateKeyException.class);
        assertThat(entryCount(claim.claimId())).isEqualTo(1);
    }

    @Test
    @DisplayName("결의 행 잠금과 결의당 전표 UNIQUE를 모두 빼면 같은 결의에 전표가 2건 생긴다 (보호 장치를 뺀 경우)")
    void withoutRowLockAndUniqueIndexTwoEntriesAreCreated() throws Exception {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(DEC_1, 11000, 10000, 1000));
        OWNER_JDBC.execute("DROP INDEX ux_journal_entry_claim_normal");
        try {
            List<Throwable> errors = approveTwiceWithoutRowLock(claim);

            assertThat(errors).isEmpty();
            assertThat(entryCount(claim.claimId())).isEqualTo(2);
        } finally {
            OWNER_JDBC.update("DELETE FROM journal_line WHERE journal_entry_id IN "
                    + "(SELECT journal_entry_id FROM journal_entry WHERE source_claim_id = ?)", claim.claimId());
            OWNER_JDBC.update("DELETE FROM journal_entry WHERE source_claim_id = ?", claim.claimId());
            OWNER_JDBC.execute("CREATE UNIQUE INDEX ux_journal_entry_claim_normal ON journal_entry "
                    + "(CASE WHEN entry_type = 'NORMAL' THEN source_claim_id END)");
        }
    }

    @Test
    @DisplayName("작성자 본인은 결재자로 지정돼 있어도 승인할 수 없다")
    void writerCannotApproveOwnClaim() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(DEC_1, 11000, 10000, 1000));
        OWNER_JDBC.update("UPDATE expense_claim SET approver_member_id = writer_member_id WHERE claim_id = ?", claim.claimId());

        assertError(ErrorCode.SELF_APPROVAL_NOT_ALLOWED,
                () -> approvalService.approve(claim.claimId(), claim.writerId(), "login" + claim.writerId()));
        assertUntouched(claim);
    }

    @Test
    @DisplayName("결의에 저장된 결재자가 아니면 승인·반려할 수 없다")
    void onlyAssignedApproverCanDecide() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(DEC_1, 11000, 10000, 1000));
        long stranger = fixture.anotherMember(claim.departmentCode());

        assertError(ErrorCode.NOT_CLAIM_APPROVER,
                () -> approvalService.approve(claim.claimId(), stranger, "login" + stranger));
        assertError(ErrorCode.NOT_CLAIM_APPROVER,
                () -> approvalService.reject(claim.claimId(), "사유", stranger, "login" + stranger));
        assertUntouched(claim);
    }

    @Test
    @DisplayName("없는 결의는 404 CLAIM_NOT_FOUND")
    void missingClaim() {
        assertError(ErrorCode.CLAIM_NOT_FOUND, () -> approvalService.approve(-1L, 1L, "nobody"));
    }

    @Test
    @DisplayName("반려하면 사유를 결재 이력에 남기고 전표는 만들지 않는다. 반려된 결의는 승인할 수 없다")
    void rejectKeepsReasonAndBlocksApproval() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(DEC_1, 11000, 10000, 1000));

        ClaimDecisionResult result = approvalService.reject(claim.claimId(), "용도를 구체적으로 적어 주세요",
                claim.approverId(), claim.approverLoginId());

        assertThat(result.claimStatus()).isEqualTo("REJECTED");
        assertThat(result.journalEntryId()).isNull();
        assertThat(claimStatus(claim.claimId())).isEqualTo("REJECTED");
        assertThat(appJdbc.queryForObject("SELECT reason FROM approval_history WHERE claim_id = ? AND action_type = 'REJECT'",
                String.class, claim.claimId())).isEqualTo("용도를 구체적으로 적어 주세요");
        assertThat(entryCount(claim.claimId())).isZero();

        assertError(ErrorCode.CLAIM_NOT_SUBMITTED,
                () -> approvalService.approve(claim.claimId(), claim.approverId(), claim.approverLoginId()));
    }

    @Test
    @DisplayName("반려 사유가 비어 있으면 400이고 결의는 그대로다")
    void rejectRequiresReason() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(DEC_1, 11000, 10000, 1000));

        assertError(ErrorCode.INVALID_REQUEST,
                () -> approvalService.reject(claim.claimId(), " ", claim.approverId(), claim.approverLoginId()));
        assertUntouched(claim);
    }

    @Test
    @DisplayName("취소된 카드 내역이 담긴 결의는 승인하지 않는다 (409, 반려 후 수정)")
    void canceledTransactionBlocksApproval() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(DEC_1, 11000, 10000, 1000));
        fixture.cancel(claim, claim.cardTransactionIds().get(0));

        assertError(ErrorCode.CLAIM_HAS_CANCELED_TRANSACTION,
                () -> approvalService.approve(claim.claimId(), claim.approverId(), claim.approverLoginId()));
        assertUntouched(claim);
    }

    @Test
    @DisplayName("거래월이 마감 중이면 409 CLOSING_IN_PROGRESS로 승인하지 않는다")
    void closingMonthBlocksApproval() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(LocalDateTime.of(2025, 1, 15, 12, 0), 11000, 10000, 1000));
        insertClosingRun("202501", "CLOSING");

        assertError(ErrorCode.CLOSING_IN_PROGRESS,
                () -> approvalService.approve(claim.claimId(), claim.approverId(), claim.approverLoginId()));
        assertUntouched(claim);
    }

    @Test
    @DisplayName("거래월이 확정됐으면 다음 열린 달을 귀속월로 한다 (확정된 달이 이어지면 그다음 달)")
    void confirmedMonthMovesToNextOpenMonth() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(LocalDateTime.of(2025, 2, 27, 12, 0), 11000, 10000, 1000));
        insertClosingRun("202502", "CONFIRMED");
        insertClosingRun("202503", "CONFIRMED");
        insertClosingRun("202504", "MISMATCH");

        ClaimDecisionResult result = approvalService.approve(claim.claimId(), claim.approverId(), claim.approverLoginId());

        assertThat(accountingMonth(result.journalEntryId())).isEqualTo("202504");
    }

    @Test
    @DisplayName("귀속월이 서로 다른 카드 내역이 한 결의에 섞이면 409 CLAIM_SPANS_MONTHS")
    void claimSpanningMonthsIsRejected() {
        SubmittedClaim claim = fixture.submittedClaim(
                new CardTx(LocalDateTime.of(2026, 11, 30, 23, 0), 11000, 10000, 1000),
                new CardTx(DEC_1, 5500, 5000, 500));

        assertError(ErrorCode.CLAIM_SPANS_MONTHS,
                () -> approvalService.approve(claim.claimId(), claim.approverId(), claim.approverLoginId()));
        assertUntouched(claim);
    }

    @Test
    @DisplayName("확정된 달 거래와 다음 달 거래는 같은 귀속월이 되어 승인된다")
    void confirmedMonthAndNextMonthShareAccountingMonth() {
        SubmittedClaim claim = fixture.submittedClaim(
                new CardTx(LocalDateTime.of(2025, 5, 31, 23, 0), 11000, 10000, 1000),
                new CardTx(LocalDateTime.of(2025, 6, 1, 9, 0), 5500, 5000, 500));
        insertClosingRun("202505", "CONFIRMED");

        ClaimDecisionResult result = approvalService.approve(claim.claimId(), claim.approverId(), claim.approverLoginId());

        assertThat(accountingMonth(result.journalEntryId())).isEqualTo("202506");
    }

    @Test
    @DisplayName("분개 줄 저장이 중간에 실패하면 전표·결재 이력·결의 상태가 모두 롤백된다")
    void failureInsideApprovalRollsBackEverything() {
        SubmittedClaim claim = fixture.submittedClaim(
                new CardTx(DEC_1, 11000, 10000, 1000),
                new CardTx(DEC_1.plusHours(1), 5500, 5000, 500));
        OWNER_JDBC.update("UPDATE expense_claim_item SET account_code = NULL WHERE card_transaction_id = ?",
                claim.cardTransactionIds().get(1));

        assertThatThrownBy(() -> approvalService.approve(claim.claimId(), claim.approverId(), claim.approverLoginId()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertUntouched(claim);
    }

    @Test
    @DisplayName("차변 합계와 대변 합계가 다르면 전표를 저장하지 않는다")
    void unbalancedEntryIsNotSaved() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(DEC_1, 11000, 10000, 1000));
        ClaimItem broken = new ClaimItem(claim.cardTransactionIds().get(0), "C01", "811", claim.departmentCode(), DEC_1,
                new java.math.BigDecimal("11000"), new java.math.BigDecimal("10000"), new java.math.BigDecimal("999"), false);

        assertError(ErrorCode.JOURNAL_NOT_BALANCED, () -> transactionTemplate.executeWithoutResult(status ->
                journalEntryService.createForClaim(claim.claimId(), List.of(broken), claim.approverLoginId())));
        assertThat(entryCount(claim.claimId())).isZero();
    }

    @Test
    @DisplayName("전표 생성은 승인 트랜잭션 밖에서 부를 수 없다")
    void journalEntryNeedsApprovalTransaction() {
        SubmittedClaim claim = fixture.submittedClaim(new CardTx(DEC_1, 11000, 10000, 1000));
        List<ClaimItem> items = claimApprovalMapper.selectItems(claim.claimId());

        assertThatThrownBy(() -> journalEntryService.createForClaim(claim.claimId(), items, claim.approverLoginId()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(entryCount(claim.claimId())).isZero();
    }

    // 운영 승인 흐름에서 결의 행 잠금만 뺌. 두 요청이 모두 SUBMITTED를 읽은 뒤 진행하도록 맞춤
    private List<Throwable> approveTwiceWithoutRowLock(SubmittedClaim claim) throws Exception {
        CyclicBarrier bothRead = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<?>> futures = List.of(
                    pool.submit(() -> approveWithoutRowLock(claim, bothRead)),
                    pool.submit(() -> approveWithoutRowLock(claim, bothRead)));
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

    private void approveWithoutRowLock(SubmittedClaim claim, CyclicBarrier bothRead) {
        transactionTemplate.executeWithoutResult(status -> {
            String claimStatus = appJdbc.queryForObject(
                    "SELECT claim_status FROM expense_claim WHERE claim_id = ?", String.class, claim.claimId());
            try {
                bothRead.await(30, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            if (!"SUBMITTED".equals(claimStatus)) {
                throw new BusinessException(ErrorCode.CLAIM_NOT_SUBMITTED);
            }
            List<ClaimItem> items = claimApprovalMapper.selectItems(claim.claimId());
            journalEntryService.createForClaim(claim.claimId(), items, claim.approverLoginId());
            appJdbc.update("UPDATE expense_claim SET claim_status = 'APPROVED', updated_by = ? WHERE claim_id = ?",
                    claim.approverLoginId(), claim.claimId());
        });
    }

    private void insertClosingRun(String month, String status) {
        OWNER_JDBC.update("INSERT INTO closing_run (closing_run_id, closing_month, run_no, run_status, started_at, "
                + "created_by, updated_by) VALUES (seq_closing_run.NEXTVAL, ?, "
                + "(SELECT NVL(MAX(run_no), 0) + 1 FROM closing_run WHERE closing_month = ?), ?, SYSTIMESTAMP, 'TEST-P3', 'TEST-P3')",
                month, month, status);
    }

    private void assertError(ErrorCode expected, ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getErrorCode()).isEqualTo(expected));
    }

    private void assertUntouched(SubmittedClaim claim) {
        assertThat(claimStatus(claim.claimId())).isEqualTo("SUBMITTED");
        assertThat(entryCount(claim.claimId())).isZero();
        assertThat(appJdbc.queryForObject("SELECT COUNT(*) FROM approval_history WHERE claim_id = ?",
                Integer.class, claim.claimId())).isZero();
    }

    private String claimStatus(long claimId) {
        return appJdbc.queryForObject("SELECT claim_status FROM expense_claim WHERE claim_id = ?", String.class, claimId);
    }

    private int entryCount(long claimId) {
        return appJdbc.queryForObject("SELECT COUNT(*) FROM journal_entry WHERE source_claim_id = ?", Integer.class, claimId);
    }

    private int historyCount(long claimId, String actionType) {
        return appJdbc.queryForObject("SELECT COUNT(*) FROM approval_history WHERE claim_id = ? AND action_type = ?",
                Integer.class, claimId, actionType);
    }

    private String accountingMonth(long journalEntryId) {
        return appJdbc.queryForObject("SELECT accounting_month FROM journal_entry WHERE journal_entry_id = ?",
                String.class, journalEntryId);
    }

    private long balanceOf(long journalEntryId) {
        return appJdbc.queryForObject("SELECT SUM(CASE WHEN debit_credit_type = 'D' THEN amount ELSE -amount END) "
                + "FROM journal_line WHERE journal_entry_id = ?", Long.class, journalEntryId);
    }
}
