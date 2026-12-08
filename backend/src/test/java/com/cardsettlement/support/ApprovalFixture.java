package com.cardsettlement.support;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 결의 상신 기능(백엔드 B)이 아직 없어 스키마 계정으로 SUBMITTED 결의를 직접 만듦.
 * 부서·사용자·카드는 결의마다 새로 만들어 테스트끼리 데이터가 섞이지 않게 함.
 * 만든 행에는 테스트 클래스마다 다른 created_by를 남기고, 클래스가 끝나면 그 표시로 지움.
 */
public class ApprovalFixture {

    public static final String CARD_COMPANY = "C01";

    private final JdbcTemplate owner;
    private final String createdBy;

    public ApprovalFixture(JdbcTemplate owner, String createdBy) {
        this.owner = owner;
        this.createdBy = createdBy;
    }

    public record CardTx(LocalDateTime transactedAt, long total, long supply, long vat) {
    }

    public record SubmittedClaim(long claimId, String departmentCode, long writerId, long approverId, String approverLoginId,
                                 long cardId, List<Long> cardTransactionIds) {
    }

    public SubmittedClaim submittedClaim(CardTx... txs) {
        long writerId = next("seq_member");
        long approverId = next("seq_member");
        String departmentCode = "P" + writerId;
        owner.update("INSERT INTO department (department_code, department_name, created_by, updated_by) "
                + "VALUES (?, '결재테스트부서', ?, ?)", departmentCode, createdBy, createdBy);
        insertMember(writerId, departmentCode, "사원");
        insertMember(approverId, departmentCode, "팀장");

        long cardId = next("seq_corporate_card");
        owner.update("INSERT INTO corporate_card (card_id, card_company_code, card_ref_no, card_no_last4, "
                + "holder_member_id, department_code, created_by, updated_by) VALUES (?, ?, ?, '1234', ?, ?, ?, ?)",
                cardId, CARD_COMPANY, "REF" + cardId, writerId, departmentCode, createdBy, createdBy);

        long claimId = next("seq_expense_claim");
        owner.update("INSERT INTO expense_claim (claim_id, writer_member_id, approver_member_id, claim_status, "
                + "idempotency_key, submitted_at, created_by, updated_by) VALUES (?, ?, ?, 'SUBMITTED', ?, SYSTIMESTAMP, ?, ?)",
                claimId, writerId, approverId, UUID.randomUUID().toString(), createdBy, createdBy);
        owner.update("INSERT INTO expense_claim_allocation (claim_allocation_id, claim_id, department_code, "
                + "allocation_rate, created_by, updated_by) VALUES (seq_expense_claim_allocation.NEXTVAL, ?, ?, 100, ?, ?)",
                claimId, departmentCode, createdBy, createdBy);

        List<Long> transactionIds = new ArrayList<>();
        for (CardTx tx : txs) {
            long transactionId = insertCardTransaction(cardId, "P3-" + next("seq_card_transaction"), "APPROVAL", tx);
            owner.update("INSERT INTO expense_claim_item (claim_item_id, claim_id, card_transaction_id, account_code, "
                    + "purpose, created_by, updated_by) VALUES (seq_expense_claim_item.NEXTVAL, ?, ?, '811', '팀 회식', ?, ?)",
                    claimId, transactionId, createdBy, createdBy);
            transactionIds.add(transactionId);
        }
        return new SubmittedClaim(claimId, departmentCode, writerId, approverId, "login" + approverId, cardId, transactionIds);
    }

    /**
     * 부서장으로 지정. 인증 필터가 부서장에게 APPROVER 권한을 붙임.
     */
    public void assignManager(String departmentCode, long memberId) {
        owner.update("UPDATE department SET manager_member_id = ? WHERE department_code = ?", memberId, departmentCode);
    }

    public String newDepartment() {
        String departmentCode = "A" + next("seq_member");
        owner.update("INSERT INTO department (department_code, department_name, created_by, updated_by) "
                + "VALUES (?, '배부테스트부서', ?, ?)", departmentCode, createdBy, createdBy);
        return departmentCode;
    }

    /**
     * 결의의 부서 배부 비율을 바꿈. 상신 기능(백엔드 B)이 저장하는 expense_claim_allocation을 대신 채움.
     */
    public void allocate(long claimId, Map<String, Integer> ratesByDepartment) {
        owner.update("DELETE FROM expense_claim_allocation WHERE claim_id = ?", claimId);
        ratesByDepartment.forEach((departmentCode, rate) -> owner.update(
                "INSERT INTO expense_claim_allocation (claim_allocation_id, claim_id, department_code, allocation_rate, "
                        + "created_by, updated_by) VALUES (seq_expense_claim_allocation.NEXTVAL, ?, ?, ?, ?, ?)",
                claimId, departmentCode, rate, createdBy, createdBy));
    }

    public long anotherMember(String departmentCode) {
        long memberId = next("seq_member");
        insertMember(memberId, departmentCode, "사원");
        return memberId;
    }

    /**
     * 원 승인과 같은 (카드사, 승인번호)로 전액 취소 내역을 넣음. 금액도 원 승인과 같고 양수.
     */
    public long cancel(long approvalTransactionId, LocalDateTime canceledAt) {
        CardTx approved = owner.queryForObject("SELECT total_amount, supply_amount, vat_amount FROM card_transaction "
                        + "WHERE card_transaction_id = ?",
                (rs, i) -> new CardTx(canceledAt, rs.getLong(1), rs.getLong(2), rs.getLong(3)), approvalTransactionId);
        return partialCancel(approvalTransactionId, approved);
    }

    // 금액이 원 승인과 다른 취소(부분 취소, 범위 밖)
    public long partialCancel(long approvalTransactionId, CardTx cancel) {
        long transactionId = next("seq_card_transaction");
        Timestamp at = Timestamp.valueOf(cancel.transactedAt());
        owner.update("INSERT INTO card_transaction (card_transaction_id, card_company_code, approval_no, transaction_type, "
                + "card_id, transacted_at, total_amount, supply_amount, vat_amount, merchant_name, registered_at, "
                + "received_at, created_by) SELECT ?, card_company_code, approval_no, 'CANCEL', card_id, ?, ?, ?, ?, "
                + "merchant_name, ?, ?, ? FROM card_transaction WHERE card_transaction_id = ?",
                transactionId, at, cancel.total(), cancel.supply(), cancel.vat(), at, at, createdBy, approvalTransactionId);
        return transactionId;
    }

    public String approvalNo(long cardTransactionId) {
        return owner.queryForObject(
                "SELECT approval_no FROM card_transaction WHERE card_transaction_id = ?", String.class, cardTransactionId);
    }

    /**
     * 이 표시로 만든 행을 자식 테이블부터 지움. 컨테이너를 다른 테스트 클래스와 같이 써서,
     * 남겨 두면 카드 내역 테스트의 card_transaction 삭제가 FK에 걸림.
     * 반대 분개는 원 전표와 같은 결의 ID를 가지므로 결의 기준으로 함께 지움.
     */
    public void deleteCreatedData() {
        String claims = "SELECT claim_id FROM expense_claim WHERE created_by = ?";
        owner.update("DELETE FROM allocation_result WHERE journal_entry_id IN "
                + "(SELECT journal_entry_id FROM journal_entry WHERE source_claim_id IN (" + claims + "))", createdBy);
        owner.update("DELETE FROM journal_line WHERE journal_entry_id IN "
                + "(SELECT journal_entry_id FROM journal_entry WHERE source_claim_id IN (" + claims + "))", createdBy);
        // 반대 분개가 원 전표를 FK로 참조하므로 먼저
        owner.update("DELETE FROM journal_entry WHERE entry_type = 'REVERSAL' AND source_claim_id IN (" + claims + ")",
                createdBy);
        owner.update("DELETE FROM journal_entry WHERE source_claim_id IN (" + claims + ")", createdBy);
        owner.update("DELETE FROM approval_history WHERE claim_id IN (" + claims + ")", createdBy);
        owner.update("DELETE FROM expense_claim_item WHERE claim_id IN (" + claims + ")", createdBy);
        owner.update("DELETE FROM expense_claim_allocation WHERE claim_id IN (" + claims + ")", createdBy);
        owner.update("DELETE FROM expense_claim WHERE created_by = ?", createdBy);
        owner.update("DELETE FROM card_transaction WHERE created_by = ?", createdBy);
        owner.update("DELETE FROM corporate_card WHERE created_by = ?", createdBy);
        // 부서장 FK가 사용자를 참조하므로 먼저 끊음
        owner.update("UPDATE department SET manager_member_id = NULL WHERE created_by = ?", createdBy);
        owner.update("DELETE FROM member WHERE created_by = ?", createdBy);
        owner.update("DELETE FROM department WHERE created_by = ?", createdBy);
    }

    private long insertCardTransaction(long cardId, String approvalNo, String type, CardTx tx) {
        long transactionId = next("seq_card_transaction");
        owner.update("INSERT INTO card_transaction (card_transaction_id, card_company_code, approval_no, transaction_type, "
                + "card_id, transacted_at, total_amount, supply_amount, vat_amount, merchant_name, registered_at, "
                + "received_at, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, '테스트식당', ?, ?, ?)",
                transactionId, CARD_COMPANY, approvalNo, type, cardId, Timestamp.valueOf(tx.transactedAt()),
                tx.total(), tx.supply(), tx.vat(), Timestamp.valueOf(tx.transactedAt()), Timestamp.valueOf(tx.transactedAt()),
                createdBy);
        return transactionId;
    }

    private void insertMember(long memberId, String departmentCode, String position) {
        owner.update("INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, "
                + "created_by, updated_by) VALUES (?, ?, 'x', ?, ?, ?, ?, ?)",
                memberId, "login" + memberId, "사용자" + memberId, departmentCode, position, createdBy, createdBy);
    }

    private long next(String sequence) {
        return owner.queryForObject("SELECT " + sequence + ".NEXTVAL FROM DUAL", Long.class);
    }
}
