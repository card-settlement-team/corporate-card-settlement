package com.cardsettlement.home.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.cardsettlement.home.dto.HomeSummaryResponse;
import com.cardsettlement.home.service.HomeSummaryService;
import com.cardsettlement.support.OracleTestSupport;

/**
 * HomeSummaryMapper 전체 집계 쿼리가 실제 Oracle 스키마(V1~V6)에서 오류 없이 실행되는지 검증.
 */
class HomeSummaryMapperTest extends OracleTestSupport {

    private static final String TEST_CREATED_BY = "TEST-HOME";
    private static final String TEST_CLOSING_MONTH = "201811";
    private static final String TEST_TRANSFER_DATE = "20181115";

    @Autowired
    HomeSummaryMapper homeSummaryMapper;

    @Autowired
    HomeSummaryService homeSummaryService;

    @Autowired
    JdbcTemplate appJdbc;

    @Test
    @DisplayName("HomeSummaryMapper의 EMPLOYEE·APPROVER·FINANCE 집계 쿼리가 실제 Oracle에서 모두 정상 실행된다")
    void allHomeSummaryQueriesExecuteOnOracle() {
        Long employeeId = appJdbc.queryForObject(
                "SELECT member_id FROM member WHERE login_id = 'kim.employee'", Long.class);
        Long financeManagerId = appJdbc.queryForObject(
                "SELECT member_id FROM member WHERE login_id = 'finance.lee'", Long.class);

        LocalDateTime fromAt = LocalDateTime.of(2026, 12, 1, 0, 0);
        LocalDateTime toExclusiveAt = LocalDateTime.of(2027, 1, 1, 0, 0);

        BigDecimal usage = homeSummaryMapper.selectMonthlyUsageAmount(employeeId, fromAt, toExclusiveAt);
        int unclaimed = homeSummaryMapper.countUnclaimedTransactions(employeeId);
        int pendingApprovals = homeSummaryMapper.countPendingApprovals(financeManagerId);
        String closingStatus = homeSummaryMapper.selectLatestClosingStatus(TEST_CLOSING_MONTH);
        int processingTransfers = homeSummaryMapper.countProcessingTransfers();
        int reconMismatches = homeSummaryMapper.countReconMismatches(TEST_CLOSING_MONTH);

        assertThat(usage).isNotNull().isGreaterThanOrEqualTo(BigDecimal.ZERO);
        assertThat(unclaimed).isGreaterThanOrEqualTo(0);
        assertThat(pendingApprovals).isGreaterThanOrEqualTo(0);
        assertThat(closingStatus).isNull();
        assertThat(processingTransfers).isGreaterThanOrEqualTo(0);
        assertThat(reconMismatches).isGreaterThanOrEqualTo(0);

        HomeSummaryResponse employeeSummary = homeSummaryService.summary(employeeId, false, false);
        assertThat(employeeSummary.pendingApprovalCount()).isNull();
        assertThat(employeeSummary.closingMonth()).isNull();

        HomeSummaryResponse financeSummary = homeSummaryService.summary(financeManagerId, true, true);
        assertThat(financeSummary.pendingApprovalCount()).isNotNull();
        assertThat(financeSummary.closingMonth()).isEqualTo("2026-11");
        assertThat(financeSummary.closingStatus()).isNotBlank();
        assertThat(financeSummary.processingTransferCount()).isNotNull();
        assertThat(financeSummary.reconMismatchCount()).isNotNull();
    }

    @Test
    @DisplayName("countReconMismatches는 CARD_BILL(recon_level=SUMMARY)과 BANK_TRANSFER 최신 회차 불일치를 집계한다")
    void countReconMismatchesReadsReconLevelColumn() {
        JdbcTemplate owner = ownerJdbc();
        Timestamp now = Timestamp.valueOf(LocalDateTime.of(2018, 12, 1, 9, 0));
        try {
            int baseline = homeSummaryMapper.countReconMismatches(TEST_CLOSING_MONTH);

            owner.update("""
                    INSERT INTO recon_result (
                           recon_result_id, recon_type, base_key, run_no, recon_level,
                           card_company_code, expected_amount, actual_amount, difference_amount,
                           match_yn, mismatch_reason, reconciled_at, created_by)
                    VALUES (seq_recon_result.NEXTVAL, 'CARD_BILL', ?, 1, 'SUMMARY',
                            'C01', 10000, 12000, 2000, 'N', 'AMOUNT_DIFF', ?, ?)
                    """, TEST_CLOSING_MONTH, now, TEST_CREATED_BY);

            owner.update("""
                    INSERT INTO recon_result (
                           recon_result_id, recon_type, base_key, run_no, recon_level,
                           transfer_no, expected_amount, actual_amount, difference_amount,
                           match_yn, mismatch_reason, reconciled_at, created_by)
                    VALUES (seq_recon_result.NEXTVAL, 'BANK_TRANSFER', ?, 1, 'DETAIL',
                            'PT20181115000001', 10000, 10001, 1, 'N', 'AMOUNT_DIFF', ?, ?)
                    """, TEST_TRANSFER_DATE, now, TEST_CREATED_BY);

            int afterInsert = homeSummaryMapper.countReconMismatches(TEST_CLOSING_MONTH);
            assertThat(afterInsert).isEqualTo(baseline + 2);
        } finally {
            owner.update("DELETE FROM recon_result WHERE created_by = ?", TEST_CREATED_BY);
        }
    }
}
