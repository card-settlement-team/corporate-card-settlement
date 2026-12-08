package com.cardsettlement.support;

import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 이체 테스트용 확정 마감과 청구 내역. 마감 배치(PR5·PR6)를 돌리는 대신 CONFIRMED 실행과 card_bill을 스키마 계정으로 넣음.
 * 테스트마다 다른 2021년 달을 써서 (카드사, 청구월) UNIQUE가 테스트끼리 부딪치지 않게 함.
 */
public class TransferFixture {

    private final JdbcTemplate owner;
    private final String createdBy;

    public TransferFixture(JdbcTemplate owner, String createdBy) {
        this.owner = owner;
        this.createdBy = createdBy;
    }

    public record FinanceMember(long memberId, String loginId) {
    }

    /**
     * 그 달을 CONFIRMED로 만들고 카드사별 청구 총액을 넣음. 반환값은 마감 실행 ID.
     */
    public long confirmedMonth(String closingMonth, Map<String, Long> billTotals) {
        long runId = owner.queryForObject("SELECT seq_closing_run.NEXTVAL FROM DUAL", Long.class);
        owner.update("INSERT INTO closing_run (closing_run_id, closing_month, run_no, run_status, started_at, finished_at, "
                + "created_by, updated_by) VALUES (?, ?, 1, 'CONFIRMED', SYSTIMESTAMP, SYSTIMESTAMP, ?, ?)",
                runId, closingMonth, createdBy, createdBy);
        billTotals.forEach((company, total) -> owner.update("INSERT INTO card_bill (card_bill_id, closing_run_id, "
                + "card_company_code, billing_month, bill_total_amount, bill_count, received_at, created_by) "
                + "VALUES (seq_card_bill.NEXTVAL, ?, ?, ?, ?, 3, SYSTIMESTAMP, ?)",
                runId, company, closingMonth, total, createdBy));
        return runId;
    }

    /**
     * 마감 중(CLOSING)인 달. 이체를 거부해야 함.
     */
    public long closingMonth(String closingMonth) {
        long runId = owner.queryForObject("SELECT seq_closing_run.NEXTVAL FROM DUAL", Long.class);
        owner.update("INSERT INTO closing_run (closing_run_id, closing_month, run_no, run_status, started_at, "
                + "created_by, updated_by) VALUES (?, ?, 1, 'CLOSING', SYSTIMESTAMP, ?, ?)",
                runId, closingMonth, createdBy, createdBy);
        return runId;
    }

    /**
     * 멱등 기록(idempotency_record.member_id FK)에 쓸 재무 사용자. API 테스트에서 토큰으로 쓰도록 FINANCE 권한을 줌.
     */
    public FinanceMember financeMember() {
        long memberId = owner.queryForObject("SELECT seq_member.NEXTVAL FROM DUAL", Long.class);
        String departmentCode = "F" + memberId;
        owner.update("INSERT INTO department (department_code, department_name, created_by, updated_by) "
                + "VALUES (?, '재무테스트부서', ?, ?)", departmentCode, createdBy, createdBy);
        owner.update("INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, "
                + "created_by, updated_by) VALUES (?, ?, 'x', ?, ?, '사원', ?, ?)",
                memberId, "finance" + memberId, "재무" + memberId, departmentCode, createdBy, createdBy);
        owner.update("INSERT INTO member_role (member_id, role_code, created_by) VALUES (?, 'FINANCE', ?)",
                memberId, createdBy);
        return new FinanceMember(memberId, "finance" + memberId);
    }

    /**
     * 이 표시로 만든 마감·청구·이체·멱등 기록을 자식 테이블부터 지움.
     */
    public void deleteCreatedData() throws InterruptedException {
        String runs = "SELECT closing_run_id FROM closing_run WHERE created_by = ?";
        // 은행 응답 반영은 별도 스레드. REQUESTED가 남아 있으면 지운 뒤에 이력이 들어와 FK 위반
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline && owner.queryForObject("SELECT COUNT(*) FROM payment_transfer "
                + "WHERE transfer_status = 'REQUESTED' AND closing_run_id IN (" + runs + ")", Integer.class, createdBy) > 0) {
            Thread.sleep(200);
        }
        owner.update("DELETE FROM payment_transfer_history WHERE payment_transfer_id IN "
                + "(SELECT payment_transfer_id FROM payment_transfer WHERE closing_run_id IN (" + runs + "))", createdBy);
        owner.update("DELETE FROM payment_transfer WHERE closing_run_id IN (" + runs + ")", createdBy);
        owner.update("DELETE FROM card_bill WHERE closing_run_id IN (" + runs + ")", createdBy);
        owner.update("DELETE FROM closing_run WHERE created_by = ?", createdBy);
        owner.update("DELETE FROM idempotency_record WHERE member_id IN "
                + "(SELECT member_id FROM member WHERE created_by = ?)", createdBy);
        owner.update("DELETE FROM member_role WHERE created_by = ?", createdBy);
        owner.update("DELETE FROM member WHERE created_by = ?", createdBy);
        owner.update("DELETE FROM department WHERE created_by = ?", createdBy);
    }
}
