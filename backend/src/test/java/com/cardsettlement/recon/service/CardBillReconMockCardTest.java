package com.cardsettlement.recon.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.cardsettlement.approval.service.ClaimApprovalService;
import com.cardsettlement.card.service.CardTransactionCollectService;
import com.cardsettlement.closing.service.MonthlyClosingService;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.idempotency.IdempotencyRequest;
import com.cardsettlement.support.ApprovalFixture;
import com.cardsettlement.support.ApprovalFixture.SubmittedClaim;
import com.cardsettlement.support.MockServerTestSupport;
import com.cardsettlement.support.TransferFixture;
import com.cardsettlement.support.TransferFixture.FinanceMember;
import com.cardsettlement.transfer.dto.TransferRegisterRequest;
import com.cardsettlement.transfer.dto.TransferRegisterResponse;
import com.cardsettlement.transfer.service.TransferService;

/**
 * 청구 대사와 마감 확정 거부를 실제 모의 카드사(mock-card 컨테이너)로 증명.
 * 거래 발생은 모의 카드사, 우리 쪽 저장은 실제 내역 수신으로 해서 청구액과 미지급금이 다른 시스템에서 같은 거래를 원천으로 나옴.
 * 마감은 그 달 전체 전표를 보므로 다른 테스트가 쓰지 않는 2014년 달을 씀.
 */
class CardBillReconMockCardTest extends MockServerTestSupport {

    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);
    private static final String CREATED_BY = "TEST-MC-RECON";
    // 재무 사용자는 멱등 기록이 참조해 결의 데이터와 다른 표시로 따로 지움
    private static final String CREATED_BY_FINANCE = "TEST-MC-RECON-FIN";
    private static final String RUNS = "SELECT closing_run_id FROM closing_run WHERE closing_month LIKE '2014%'";

    private final ApprovalFixture fixture = new ApprovalFixture(OWNER_JDBC, CREATED_BY);
    private final TransferFixture transferFixture = new TransferFixture(OWNER_JDBC, CREATED_BY_FINANCE);

    @Autowired
    CardTransactionCollectService collectService;

    @Autowired
    ClaimApprovalService approvalService;

    @Autowired
    MonthlyClosingService closingService;

    @Autowired
    TransferService transferService;

    @Autowired
    JobExplorer jobExplorer;

    @AfterAll
    static void deleteCreatedData() throws InterruptedException {
        try {
            OWNER_JDBC.update("DELETE FROM payment_transfer_history WHERE payment_transfer_id IN "
                    + "(SELECT payment_transfer_id FROM payment_transfer WHERE closing_run_id IN (" + RUNS + "))");
            OWNER_JDBC.update("DELETE FROM payment_transfer WHERE closing_run_id IN (" + RUNS + ")");
            OWNER_JDBC.update("DELETE FROM recon_result WHERE closing_run_id IN (" + RUNS + ")");
            OWNER_JDBC.update("DELETE FROM card_bill WHERE closing_run_id IN (" + RUNS + ")");
            OWNER_JDBC.update("DELETE FROM allocation_result WHERE closing_run_id IN (" + RUNS + ")");
            OWNER_JDBC.update("DELETE FROM closing_run WHERE closing_run_id IN (" + RUNS + ")");
            new ApprovalFixture(OWNER_JDBC, CREATED_BY).deleteCreatedData();
            new TransferFixture(OWNER_JDBC, CREATED_BY_FINANCE).deleteCreatedData();
        } finally {
            OWNER_DATA_SOURCE.destroy();
        }
    }

    @Test
    @DisplayName("[11장 실제 모의 카드사] 한 카드사 청구액만 틀려도(WRONG_BILL) 그 달은 확정되지 않고 대금 이체 등록이 막힌다. "
            + "바른 청구로 다시 마감하면 확정되고 청구액대로 이체가 등록된다")
    void wrongBillBlocksConfirmAndTransfer() throws Exception {
        String month = "2014-04";
        String c01ApprovalNo = newApprovalNo("MCR");
        String c02ApprovalNo = newApprovalNo("MCR");
        cardApproval("C01-0000000007", c01ApprovalNo, 11_000L, OffsetDateTime.parse("2014-04-10T12:00:00+09:00"));
        cardApproval("C02-0000000001", c02ApprovalNo, 5_500L, OffsetDateTime.parse("2014-04-12T12:00:00+09:00"));
        approve(collectedClaim(c01ApprovalNo, c02ApprovalNo));

        // C01 승인이 1건뿐이라 차액이 붙는 거래가 모의 카드사 내부 순서와 무관하게 정해짐
        cardMode("WRONG_BILL", 1_000L, "C01");
        assertThat(billsOf(month)).containsExactly("C01 12000 1", "C02 5500 1");

        long run1 = startAndWait(month);

        assertThat(runStatus(run1)).isEqualTo("MISMATCH");
        assertThat(storedBills(run1)).containsExactly("C01 201404 12000 1", "C02 201404 5500 1");
        assertThat(reconRows(run1)).containsExactly(
                "1 SUMMARY C01 null null 11000 12000 1000 1 1 N AMOUNT_DIFF",
                "1 SUMMARY C02 null null 5500 5500 0 1 1 Y null",
                "1 DETAIL C01 " + c01ApprovalNo + " APPROVAL 11000 12000 1000 null null N AMOUNT_DIFF");
        // 확정되지 않은 달은 틀린 청구액으로 대금이 나가지 않음
        FinanceMember finance = transferFixture.financeMember();
        assertThatThrownBy(() -> registerTransfer(finance, month))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CLOSING_NOT_CONFIRMED));
        assertThat(OWNER_JDBC.queryForObject("SELECT COUNT(*) FROM payment_transfer WHERE billing_month = '201404'",
                Integer.class)).isZero();

        cardMode("NORMAL", null, null);
        long run2 = startAndWait(month);

        assertThat(runStatus(run2)).isEqualTo("CONFIRMED");
        assertThat(reconRows(run2)).containsExactly(
                "2 SUMMARY C01 null null 11000 11000 0 1 1 Y null",
                "2 SUMMARY C02 null null 5500 5500 0 1 1 Y null");
        TransferRegisterResponse registered = registerTransfer(finance, month);
        assertThat(registered.transfers()).extracting(t -> t.cardCompanyCode() + " " + t.amount() + " " + t.status())
                .containsExactly("C01 11000 PENDING", "C02 5500 PENDING");
    }

    @Test
    @DisplayName("[11장 실제 모의 카드사] 같은 달 승인 뒤 전액 취소가 오면 반대 분개로 미지급금 순액이 카드사 청구액(승인 − 취소)과 맞아 확정된다")
    void cancelInSameMonthMatchesBillAndConfirms() throws Exception {
        String month = "2014-05";
        String canceledNo = newApprovalNo("MCX");
        String keptNo = newApprovalNo("MCX");
        cardApproval("C01-0000000007", canceledNo, 33_000L, OffsetDateTime.parse("2014-05-10T12:00:00+09:00"));
        cardApproval("C01-0000000006", keptNo, 11_000L, OffsetDateTime.parse("2014-05-11T12:00:00+09:00"));
        approve(collectedClaim(canceledNo, keptNo));

        cardCancel("C01-0000000007", canceledNo, OffsetDateTime.parse("2014-05-15T09:00:00+09:00"));
        // 수신이 끝나면 원 전표가 있는 취소에 반대 분개. 5분 주기 수신이 실제로 도는 경로
        collectNow(collectService, CREATED_BY);
        assertThat(OWNER_JDBC.queryForObject("SELECT COUNT(DISTINCT je.journal_entry_id) FROM journal_entry je "
                + "JOIN journal_line jl ON jl.journal_entry_id = je.journal_entry_id "
                + "JOIN card_transaction ct ON ct.card_transaction_id = jl.card_transaction_id "
                + "WHERE je.entry_type = 'REVERSAL' AND je.accounting_month = '201405' "
                + "AND ct.approval_no = ? AND ct.transaction_type = 'CANCEL'", Integer.class, canceledNo)).isEqualTo(1);
        assertThat(billsOf(month)).containsExactly("C01 11000 1");

        long runId = startAndWait(month);

        assertThat(runStatus(runId)).isEqualTo("CONFIRMED");
        assertThat(reconRows(runId)).containsExactly("1 SUMMARY C01 null null 11000 11000 0 1 1 Y null");
    }

    // 모의 카드사에서 받은 거래로 결의를 만듦. 메인 서버의 카드 내역 수신을 실제로 거침
    private SubmittedClaim collectedClaim(String... approvalNos) {
        collectNow(collectService, CREATED_BY);
        List<Long> ids = Arrays.stream(approvalNos).map(no -> OWNER_JDBC.queryForObject(
                "SELECT card_transaction_id FROM card_transaction WHERE approval_no = ? AND transaction_type = 'APPROVAL'",
                Long.class, no)).toList();
        return fixture.submittedClaimFor(ids);
    }

    // 모의 카드사가 실제로 보내는 카드사별 청구 총액과 건수
    private static List<String> billsOf(String month) {
        return cardBills(month).items().stream()
                .map(item -> item.cardCompanyCode() + " " + item.billTotalAmount().toPlainString() + " " + item.billCount())
                .toList();
    }

    private TransferRegisterResponse registerTransfer(FinanceMember finance, String month) {
        TransferRegisterRequest body = new TransferRegisterRequest(month);
        return (TransferRegisterResponse) transferService.register(new IdempotencyRequest(finance.memberId(),
                finance.loginId(), UUID.randomUUID().toString(), "POST", "/api/transfers", body), body).getBody();
    }

    private void approve(SubmittedClaim claim) {
        approvalService.approve(claim.claimId(), claim.approverId(), claim.approverLoginId());
    }

    private long startAndWait(String month) throws InterruptedException {
        long runId = closingService.start(month, "TEST").latestRun().closingRunId();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (System.nanoTime() < deadline) {
            Long jobExecutionId = OWNER_JDBC.queryForObject(
                    "SELECT job_execution_id FROM closing_run WHERE closing_run_id = ?", Long.class, runId);
            JobExecution execution = jobExecutionId == null ? null : jobExplorer.getJobExecution(jobExecutionId);
            if (execution != null && !execution.isRunning()) {
                assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
                return runId;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("마감 배치가 60초 안에 끝나지 않음 closingRunId=" + runId);
    }

    private String runStatus(long runId) {
        return OWNER_JDBC.queryForObject("SELECT run_status FROM closing_run WHERE closing_run_id = ?",
                String.class, runId);
    }

    private List<String> storedBills(long runId) {
        return OWNER_JDBC.queryForList("SELECT card_company_code || ' ' || billing_month || ' ' || bill_total_amount "
                + "|| ' ' || bill_count FROM card_bill WHERE closing_run_id = ? ORDER BY card_company_code",
                String.class, runId);
    }

    // 회차 단계 카드사 승인번호 구분 우리금액 외부금액 차이 우리건수 외부건수 일치 사유
    private List<String> reconRows(long runId) {
        return OWNER_JDBC.query("SELECT run_no, recon_level, card_company_code, approval_no, transaction_type, "
                        + "expected_amount, actual_amount, difference_amount, expected_count, actual_count, match_yn, "
                        + "mismatch_reason FROM recon_result WHERE closing_run_id = ? "
                        + "ORDER BY CASE recon_level WHEN 'SUMMARY' THEN 0 ELSE 1 END, card_company_code, approval_no",
                (rs, i) -> {
                    StringBuilder row = new StringBuilder();
                    for (int c = 1; c <= 12; c++) {
                        row.append(c == 1 ? "" : " ").append(rs.getString(c));
                    }
                    return row.toString();
                }, runId);
    }
}
