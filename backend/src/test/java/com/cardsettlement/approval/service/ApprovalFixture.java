package com.cardsettlement.approval.service;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 결의 상신 기능(백엔드 B)이 아직 없어 스키마 계정으로 SUBMITTED 결의를 직접 만듦.
 * 부서·사용자·카드는 결의마다 새로 만들어 테스트끼리 데이터가 섞이지 않게 함.
 */
class ApprovalFixture {

    static final String CARD_COMPANY = "C01";

    private final JdbcTemplate owner;

    ApprovalFixture(JdbcTemplate owner) {
        this.owner = owner;
    }

    record CardTx(LocalDateTime transactedAt, long total, long supply, long vat) {
    }

    record SubmittedClaim(long claimId, String departmentCode, long writerId, long approverId, String approverLoginId,
                          long cardId, List<Long> cardTransactionIds) {
    }

    SubmittedClaim submittedClaim(CardTx... txs) {
        long writerId = next("seq_member");
        long approverId = next("seq_member");
        String departmentCode = "P" + writerId;
        owner.update("INSERT INTO department (department_code, department_name, created_by, updated_by) "
                + "VALUES (?, '결재테스트부서', 'TEST-P3', 'TEST-P3')", departmentCode);
        insertMember(writerId, departmentCode, "사원");
        insertMember(approverId, departmentCode, "팀장");

        long cardId = next("seq_corporate_card");
        owner.update("INSERT INTO corporate_card (card_id, card_company_code, card_ref_no, card_no_last4, "
                + "holder_member_id, department_code, created_by, updated_by) VALUES (?, ?, ?, '1234', ?, ?, 'TEST-P3', 'TEST-P3')",
                cardId, CARD_COMPANY, "REF" + cardId, writerId, departmentCode);

        long claimId = next("seq_expense_claim");
        owner.update("INSERT INTO expense_claim (claim_id, writer_member_id, approver_member_id, claim_status, "
                + "idempotency_key, submitted_at, created_by, updated_by) VALUES (?, ?, ?, 'SUBMITTED', ?, SYSTIMESTAMP, 'TEST-P3', 'TEST-P3')",
                claimId, writerId, approverId, UUID.randomUUID().toString());
        owner.update("INSERT INTO expense_claim_allocation (claim_allocation_id, claim_id, department_code, "
                + "allocation_rate, created_by, updated_by) VALUES (seq_expense_claim_allocation.NEXTVAL, ?, ?, 100, 'TEST-P3', 'TEST-P3')",
                claimId, departmentCode);

        List<Long> transactionIds = new ArrayList<>();
        for (CardTx tx : txs) {
            long transactionId = insertCardTransaction(cardId, "P3-" + next("seq_card_transaction"), "APPROVAL", tx);
            owner.update("INSERT INTO expense_claim_item (claim_item_id, claim_id, card_transaction_id, account_code, "
                    + "purpose, created_by, updated_by) VALUES (seq_expense_claim_item.NEXTVAL, ?, ?, '811', '팀 회식', 'TEST-P3', 'TEST-P3')",
                    claimId, transactionId);
            transactionIds.add(transactionId);
        }
        return new SubmittedClaim(claimId, departmentCode, writerId, approverId, "login" + approverId, cardId, transactionIds);
    }

    long anotherMember(String departmentCode) {
        long memberId = next("seq_member");
        insertMember(memberId, departmentCode, "사원");
        return memberId;
    }

    void cancel(SubmittedClaim claim, long cardTransactionId) {
        String approvalNo = owner.queryForObject(
                "SELECT approval_no FROM card_transaction WHERE card_transaction_id = ?", String.class, cardTransactionId);
        insertCardTransaction(claim.cardId(), approvalNo, "CANCEL",
                new CardTx(LocalDateTime.of(2026, 12, 2, 9, 0), 11000, 10000, 1000));
    }

    private long insertCardTransaction(long cardId, String approvalNo, String type, CardTx tx) {
        long transactionId = next("seq_card_transaction");
        owner.update("INSERT INTO card_transaction (card_transaction_id, card_company_code, approval_no, transaction_type, "
                + "card_id, transacted_at, total_amount, supply_amount, vat_amount, merchant_name, registered_at, "
                + "received_at, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, '테스트식당', ?, ?, 'TEST-P3')",
                transactionId, CARD_COMPANY, approvalNo, type, cardId, Timestamp.valueOf(tx.transactedAt()),
                tx.total(), tx.supply(), tx.vat(), Timestamp.valueOf(tx.transactedAt()), Timestamp.valueOf(tx.transactedAt()));
        return transactionId;
    }

    private void insertMember(long memberId, String departmentCode, String position) {
        owner.update("INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, "
                + "created_by, updated_by) VALUES (?, ?, 'x', ?, ?, ?, 'TEST-P3', 'TEST-P3')",
                memberId, "login" + memberId, "사용자" + memberId, departmentCode, position);
    }

    private long next(String sequence) {
        return owner.queryForObject("SELECT " + sequence + ".NEXTVAL FROM DUAL", Long.class);
    }
}
