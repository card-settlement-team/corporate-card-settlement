package com.cardsettlement.transfer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.idempotency.IdempotencyRequest;
import com.cardsettlement.support.TransferFixture;
import com.cardsettlement.support.TransferFixture.FinanceMember;
import com.cardsettlement.support.TransferTestSupport;
import com.cardsettlement.transfer.domain.PaymentTransfer;
import com.cardsettlement.transfer.domain.TransferHistory;
import com.cardsettlement.transfer.domain.TransferUpdate;
import com.cardsettlement.transfer.dto.TransferItemResponse;
import com.cardsettlement.transfer.dto.TransferRegisterRequest;
import com.cardsettlement.transfer.dto.TransferRegisterResponse;
import com.cardsettlement.transfer.mapper.PaymentTransferMapper;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 이체 2인 승인: 동시 승인에도 은행 요청 1회, 등록자 승인 거부, DB CHECK가 마지막 방어선.
 * 보호 장치를 뺀 실험은 승인 경로를 테스트 안에서 다시 짜서 실제 Oracle, 실제 스레드, 네트워크 너머 모의 은행으로 돌림.
 * 테스트마다 다른 2018년 1~9월을 씀.
 */
class TransferApprovalTest extends TransferTestSupport {

    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);
    private static final String CREATED_BY = "TEST-P9A";
    private static final long AMOUNT = 1_000_000L;
    // Oracle 23ai는 객체 권한이 없으면 ORA-01031 대신 ORA-41900을 돌려줌
    private static final int ORA_MISSING_PRIVILEGE = 41900;
    private static final List<String> APP_UPDATE_COLUMNS = List.of("transfer_status", "inquiry_count", "next_inquiry_at",
            "last_inquiry_at", "approved_by", "approved_at", "requested_at", "completed_at", "bank_transaction_no",
            "bank_result_code", "bank_result_message", "updated_at", "updated_by");

    private final TransferFixture fixture = new TransferFixture(OWNER_JDBC, CREATED_BY);

    @Autowired
    TransferService transferService;

    @Autowired
    TransferDispatcher transferDispatcher;

    @Autowired
    PaymentTransferMapper transferMapper;

    @Autowired
    TransactionTemplate transactionTemplate;

    private FinanceMember registrar;

    @BeforeEach
    void setUp() {
        BANK.reset();
        clock.setInstant(BASE_TIME);
        registrar = fixture.financeMember();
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
    @DisplayName("같은 이체를 재무 10명이 동시에 승인하면 1명만 202, 9명은 409 TRANSFER_NOT_APPROVABLE이고 은행 요청은 1회")
    void concurrentApprovalsSendOnce() throws Exception {
        // 결과 확인용. 승인 트랜잭션이 짧아 스레드가 실제로 겹친다는 보장이 없음. 잠금 증명은 secondApprovalWaitsForRowLock
        String transferNo = registerOne("2018-01");
        List<FinanceMember> approvers = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            approvers.add(fixture.financeMember());
        }

        List<Object> results = runConcurrently(10, i -> approve(approvers.get(i), transferNo));

        List<ResponseEntity<?>> accepted = new ArrayList<>();
        List<ErrorCode> rejected = new ArrayList<>();
        for (Object result : results) {
            if (result instanceof ResponseEntity<?> response) {
                accepted.add(response);
            } else {
                rejected.add(((BusinessException) result).getErrorCode());
            }
        }
        assertThat(accepted).hasSize(1);
        assertThat(accepted.get(0).getStatusCode().value()).isEqualTo(202);
        assertThat(rejected).hasSize(9).containsOnly(ErrorCode.TRANSFER_NOT_APPROVABLE);

        assertThat(awaitStatus(transferNo, "DONE")).isEqualTo("DONE");
        assertThat(BANK.postCount(transferNo)).isEqualTo(1);
        assertThat(BANK.processCount(transferNo)).isEqualTo(1);
        assertThat(requestHistoryCount(transferNo)).isEqualTo(1);
        // 승인자는 202를 받은 사람. 거절된 9명의 멱등 기록은 남지 않음
        TransferItemResponse body = (TransferItemResponse) accepted.get(0).getBody();
        assertThat(approvedBy(transferNo)).isEqualTo(body.approvedBy());
        assertThat(approvers).extracting(FinanceMember::loginId).contains(body.approvedBy());
        assertThat(OWNER_JDBC.queryForObject("SELECT COUNT(*) FROM idempotency_record WHERE request_path = ?",
                Integer.class, "/api/transfers/" + transferNo + "/approve")).isEqualTo(1);
    }

    @Test
    @DisplayName("[11장] 먼저 잠근 승인이 커밋하기 전이면 두 번째 승인은 이체 행 잠금에서 기다렸다가 REQUESTED를 읽고 409, 은행 요청은 1회")
    void secondApprovalWaitsForRowLock() throws Exception {
        // 첫 승인을 커밋 전에 붙잡아 두 승인이 반드시 겹치게 함
        String transferNo = registerOne("2018-09");
        FinanceMember first = fixture.financeMember();
        FinanceMember second = fixture.financeMember();
        CountDownLatch firstApproved = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> firstApproval = pool.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                transferService.approveInTransaction(transferNo, first.loginId());
                firstApproved.countDown();
                await(releaseFirst);
            }));
            assertThat(firstApproved.await(10, TimeUnit.SECONDS)).isTrue();
            Future<ResponseEntity<?>> secondApproval = pool.submit(() -> approve(second, transferNo));

            Thread.sleep(500);
            assertThat(secondApproval.isDone()).isFalse();
            releaseFirst.countDown();
            firstApproval.get(10, TimeUnit.SECONDS);

            assertThatThrownBy(() -> secondApproval.get(10, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(BusinessException.class)
                    .satisfies(e -> assertThat(((BusinessException) e.getCause()).getErrorCode())
                            .isEqualTo(ErrorCode.TRANSFER_NOT_APPROVABLE));
        } finally {
            releaseFirst.countDown();
            pool.shutdownNow();
        }
        assertThat(awaitStatus(transferNo, "DONE")).isEqualTo("DONE");
        assertThat(approvedBy(transferNo)).isEqualTo(first.loginId());
        assertThat(BANK.postCount(transferNo)).isEqualTo(1);
    }

    @Test
    @DisplayName("[11장] 등록한 사람이 승인하면 403 SELF_TRANSFER_APPROVAL_NOT_ALLOWED, 이체는 PENDING이고 은행에 가지 않는다")
    void registrarCannotApprove() throws Exception {
        String transferNo = registerOne("2018-02");

        assertError(ErrorCode.SELF_TRANSFER_APPROVAL_NOT_ALLOWED, () -> approve(registrar, transferNo));

        Thread.sleep(300);
        assertThat(transferStatus(transferNo)).isEqualTo("PENDING");
        assertThat(approvedBy(transferNo)).isNull();
        assertThat(requestHistoryCount(transferNo)).isZero();
        assertThat(BANK.totalPostCount()).isZero();
    }

    @Test
    @DisplayName("검사 순서는 404 → 403 → 409. 이미 승인된 이체도 등록자에게는 403, 다른 사람에게는 409")
    void checkOrder() throws Exception {
        String transferNo = registerOne("2018-03");
        FinanceMember approver = fixture.financeMember();
        FinanceMember other = fixture.financeMember();
        approve(approver, transferNo);
        awaitStatus(transferNo, "DONE");

        assertError(ErrorCode.TRANSFER_NOT_FOUND, () -> approve(registrar, "PT20990101999999"));
        assertError(ErrorCode.SELF_TRANSFER_APPROVAL_NOT_ALLOWED, () -> approve(registrar, transferNo));
        assertError(ErrorCode.TRANSFER_NOT_APPROVABLE, () -> approve(other, transferNo));
        assertThat(approvedBy(transferNo)).isEqualTo(approver.loginId());
        assertThat(BANK.postCount(transferNo)).isEqualTo(1);
    }

    @Test
    @DisplayName("[보호 장치 제거] 이체 행 잠금만 빼면 두 승인이 모두 PENDING을 읽지만, 조건부 UPDATE가 두 번째를 0건으로 막아 은행 요청은 1회")
    void withoutRowLockConditionalUpdateStopsSecond() throws Exception {
        String transferNo = registerOne("2018-04");
        FinanceMember first = fixture.financeMember();
        FinanceMember second = fixture.financeMember();

        List<Object> results = approveTwiceWithoutRowLock(transferNo, first, second, true);

        assertThat(results).filteredOn(r -> r instanceof BusinessException).hasSize(1)
                .allSatisfy(r -> assertThat(((BusinessException) r).getErrorCode())
                        .isEqualTo(ErrorCode.TRANSFER_NOT_APPROVABLE));
        assertThat(awaitStatus(transferNo, "DONE")).isEqualTo("DONE");
        assertThat(BANK.postCount(transferNo)).isEqualTo(1);
        assertThat(requestHistoryCount(transferNo)).isEqualTo(1);
    }

    @Test
    @DisplayName("[보호 장치 제거] 이체 행 잠금과 상태 재확인을 모두 빼면 두 승인이 모두 커밋되어 은행 요청이 2번 나간다. 은행 멱등키(이체번호) 덕분에 처리는 1회")
    void withoutRowLockAndRecheckBankIsCalledTwice() throws Exception {
        String transferNo = registerOne("2018-05");
        FinanceMember first = fixture.financeMember();
        FinanceMember second = fixture.financeMember();
        // 첫 요청이 은행에 머무는 동안 두 번째 요청도 REQUESTED를 읽고 은행으로 감
        BANK.requestDelay(1_000);

        List<Object> results = approveTwiceWithoutRowLock(transferNo, first, second, false);

        assertThat(results).noneMatch(r -> r instanceof Exception);
        assertThat(awaitStatus(transferNo, "DONE")).isEqualTo("DONE");
        assertThat(awaitPostCount(transferNo, 2)).isEqualTo(2);
        assertThat(BANK.processCount(transferNo)).isEqualTo(1);
        assertThat(requestHistoryCount(transferNo)).isEqualTo(2);
    }

    @Test
    @DisplayName("[보호 장치 제거] 앱의 등록자 검사를 건너뛰고 승인을 저장해도 CHECK(승인자 ≠ 등록자)가 거부한다")
    void checkConstraintRejectsSelfApproval() throws Exception {
        String transferNo = registerOne("2018-06");
        long transferId = transferId(transferNo);

        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status ->
                transferMapper.updateApproved(transferId, registrar.loginId(), LocalDateTime.now(clock))))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("CK_PAYMENT_TRANSFER_APPROVER");

        assertThat(transferStatus(transferNo)).isEqualTo("PENDING");
        assertThat(approvedBy(transferNo)).isNull();
    }

    @Test
    @DisplayName("승인 없이 PENDING을 REQUESTED로 바꾸는 예전 경로는 CHECK(PENDING이 아니면 승인자 있음)가 거부한다")
    void checkConstraintRejectsRequestWithoutApprover() throws Exception {
        String transferNo = registerOne("2018-07");
        long transferId = transferId(transferNo);
        LocalDateTime now = LocalDateTime.now(clock);
        TransferUpdate requestedWithoutApproval = new TransferUpdate(transferId, PaymentTransfer.PENDING, 0,
                PaymentTransfer.REQUESTED, 0, null, null, now, null, null, null, null, registrar.loginId());

        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status ->
                transferMapper.updateState(requestedWithoutApproval)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("CK_PAYMENT_TRANSFER_APPROVED");

        assertThat(transferStatus(transferNo)).isEqualTo("PENDING");
        assertThat(BANK.totalPostCount()).isZero();
    }

    @Test
    @DisplayName("[보호 장치 제거] 앱 검사와 CHECK(승인자 ≠ 등록자)를 모두 빼면 등록자 본인 승인이 저장된다")
    void withoutCheckSelfApprovalIsSaved() throws Exception {
        String transferNo = registerOne("2018-08");
        long transferId = transferId(transferNo);
        OWNER_JDBC.execute("ALTER TABLE payment_transfer DROP CONSTRAINT ck_payment_transfer_approver");
        try {
            transactionTemplate.executeWithoutResult(status ->
                    transferMapper.updateApproved(transferId, registrar.loginId(), LocalDateTime.now(clock)));

            assertThat(transferStatus(transferNo)).isEqualTo("REQUESTED");
            assertThat(approvedBy(transferNo)).isEqualTo(registrar.loginId());
        } finally {
            // 위반 행이 있으면 CHECK를 다시 못 붙임. 승인 대기로 되돌린 뒤 복구
            OWNER_JDBC.update("UPDATE payment_transfer SET transfer_status = 'PENDING', approved_by = NULL, "
                    + "approved_at = NULL, requested_at = NULL WHERE payment_transfer_id = ?", transferId);
            OWNER_JDBC.execute("ALTER TABLE payment_transfer ADD CONSTRAINT ck_payment_transfer_approver "
                    + "CHECK (approved_by IS NULL OR approved_by <> created_by)");
        }
    }

    @Test
    @DisplayName("앱 계정의 payment_transfer UPDATE 권한은 상태, 재조회, 승인, 은행 결과 컬럼뿐이다")
    void appAccountUpdatesOnlyStateColumns() {
        List<String> tablePrivileges = appJdbc.queryForList("SELECT privilege FROM all_tab_privs "
                + "WHERE grantee = 'CCS_APP' AND table_name = 'PAYMENT_TRANSFER'", String.class);
        List<String> updatableColumns = appJdbc.queryForList("SELECT LOWER(column_name) FROM all_col_privs "
                + "WHERE grantee = 'CCS_APP' AND table_name = 'PAYMENT_TRANSFER' AND privilege = 'UPDATE'", String.class);

        assertThat(tablePrivileges).containsExactlyInAnyOrder("SELECT", "INSERT");
        assertThat(updatableColumns).containsExactlyInAnyOrderElementsOf(APP_UPDATE_COLUMNS);
    }

    @Test
    @DisplayName("[11장] 등록 뒤 앱 계정으로 금액, 계좌, 등록자를 바꾸려 하면 DB가 권한 없음으로 거부한다")
    void appAccountCannotChangeRegisteredTransfer() {
        String transferNo = registerOne("2017-01");

        for (String column : List.of("transfer_amount", "withdraw_bank_code", "withdraw_account_no",
                "deposit_bank_code", "deposit_account_no", "deposit_holder_name", "created_by")) {
            assertThatThrownBy(() -> appJdbc.update("UPDATE payment_transfer SET " + column + " = " + column
                    + " WHERE transfer_no = ?", transferNo))
                    .as(column)
                    .satisfies(e -> assertThat(oracleErrorCode(e)).isEqualTo(ORA_MISSING_PRIVILEGE))
                    .hasMessageContaining("missing UPDATE privilege");
        }
    }

    @Test
    @DisplayName("[보호 장치 제거] 앱 계정에 테이블 전체 UPDATE를 주면 등록 뒤 바꾼 금액과 입금 계좌가 승인을 거쳐 그대로 은행에 나간다")
    void withTableUpdateGrantChangedAmountGoesToBank() throws Exception {
        String transferNo = registerOne("2017-02");
        OWNER_JDBC.execute("GRANT UPDATE ON payment_transfer TO CCS_APP");
        try {
            appJdbc.update("UPDATE payment_transfer SET transfer_amount = 9000000, deposit_account_no = '999-99-999999' "
                    + "WHERE transfer_no = ?", transferNo);
        } finally {
            // 테이블 UPDATE를 회수하면 컬럼 UPDATE도 함께 빠짐. V9와 같은 컬럼 목록으로 다시 부여
            OWNER_JDBC.execute("REVOKE UPDATE ON payment_transfer FROM CCS_APP");
            OWNER_JDBC.execute("GRANT UPDATE (" + String.join(", ", APP_UPDATE_COLUMNS) + ") ON payment_transfer TO CCS_APP");
        }

        approve(fixture.financeMember(), transferNo);

        assertThat(awaitPostCount(transferNo, 1)).isEqualTo(1);
        JsonNode sent = BANK.receivedBodies(transferNo).get(0);
        assertThat(sent.get("amount").decimalValue()).isEqualByComparingTo(new BigDecimal("9000000"));
        assertThat(sent.get("depositAccountNo").asText()).isEqualTo("999-99-999999");
    }

    /**
     * 승인 경로에서 FOR UPDATE를 뺀 것. keepStatusCondition이 false면 UPDATE의 상태 조건까지 뺌.
     * 두 승인이 모두 상태를 읽은 뒤에 쓰도록 맞춤.
     */
    private List<Object> approveTwiceWithoutRowLock(String transferNo, FinanceMember first, FinanceMember second,
                                                    boolean keepStatusCondition) throws Exception {
        CyclicBarrier bothRead = new CyclicBarrier(2);
        List<FinanceMember> approvers = List.of(first, second);
        return runConcurrently(2, i -> {
            approveWithoutRowLock(transferNo, approvers.get(i).loginId(), bothRead, keepStatusCondition);
            return "APPROVED";
        });
    }

    private void approveWithoutRowLock(String transferNo, String loginId, CyclicBarrier bothRead,
                                       boolean keepStatusCondition) {
        transactionTemplate.executeWithoutResult(status -> {
            PaymentTransfer transfer = transferMapper.selectByTransferNo(transferNo);
            try {
                bothRead.await(30, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            if (!PaymentTransfer.PENDING.equals(transfer.transferStatus())) {
                throw new BusinessException(ErrorCode.TRANSFER_NOT_APPROVABLE);
            }
            LocalDateTime now = LocalDateTime.now(clock);
            long transferId = transfer.paymentTransferId();
            if (keepStatusCondition) {
                if (transferMapper.updateApproved(transferId, loginId, now) != 1) {
                    throw new BusinessException(ErrorCode.TRANSFER_NOT_APPROVABLE);
                }
            } else {
                appJdbc.update("UPDATE payment_transfer SET transfer_status = 'REQUESTED', approved_by = ?, "
                        + "approved_at = ?, requested_at = ?, updated_by = ? WHERE payment_transfer_id = ?",
                        loginId, now, now, loginId, transferId);
            }
            transferMapper.insertHistory(new TransferHistory(transferId, TransferHistory.REQUEST,
                    PaymentTransfer.PENDING, PaymentTransfer.REQUESTED, null, null, null, null, null, now, loginId));
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    transferDispatcher.dispatch(List.of(transferId), loginId, null);
                }
            });
        });
    }

    private String registerOne(String billingMonth) {
        fixture.confirmedMonth(billingMonth.replace("-", ""), Map.of("C01", AMOUNT));
        TransferRegisterRequest body = new TransferRegisterRequest(billingMonth);
        TransferRegisterResponse response = (TransferRegisterResponse) transferService.register(
                new IdempotencyRequest(registrar.memberId(), registrar.loginId(), UUID.randomUUID().toString(), "POST",
                        "/api/transfers", body), body).getBody();
        return response.transfers().get(0).transferNo();
    }

    private ResponseEntity<?> approve(FinanceMember approver, String transferNo) {
        return transferService.approve(new IdempotencyRequest(approver.memberId(), approver.loginId(),
                UUID.randomUUID().toString(), "POST", "/api/transfers/" + transferNo + "/approve", null), transferNo);
    }

    private void assertError(ErrorCode expected, Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private long transferId(String transferNo) {
        return appJdbc.queryForObject("SELECT payment_transfer_id FROM payment_transfer WHERE transfer_no = ?",
                Long.class, transferNo);
    }

    private String approvedBy(String transferNo) {
        return appJdbc.queryForObject("SELECT approved_by FROM payment_transfer WHERE transfer_no = ?",
                String.class, transferNo);
    }

    private int requestHistoryCount(String transferNo) {
        return appJdbc.queryForObject("SELECT COUNT(*) FROM payment_transfer_history h JOIN payment_transfer t "
                + "ON t.payment_transfer_id = h.payment_transfer_id "
                + "WHERE t.transfer_no = ? AND h.event_type = 'REQUEST'", Integer.class, transferNo);
    }

    private int awaitPostCount(String transferNo, int expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (BANK.postCount(transferNo) < expected && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        return BANK.postCount(transferNo);
    }

    private static int oracleErrorCode(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                return sql.getErrorCode();
            }
        }
        return -1;
    }
}
