-- 앱 계정 권한 (CCS_OWNER가 실행)
-- 수정 불가 8개는 SELECT, INSERT만. 앱 코드가 UPDATE·DELETE하면 ORA-01031

GRANT SELECT, INSERT, UPDATE ON department TO CCS_APP;
GRANT SELECT, INSERT, UPDATE ON member TO CCS_APP;
GRANT SELECT, INSERT, DELETE ON member_role TO CCS_APP;
GRANT SELECT ON card_company TO CCS_APP;
GRANT SELECT, INSERT, UPDATE ON corporate_card TO CCS_APP;
GRANT SELECT, INSERT ON card_transaction TO CCS_APP;
GRANT SELECT, INSERT, UPDATE ON expense_claim TO CCS_APP;
GRANT SELECT, INSERT, UPDATE, DELETE ON expense_claim_item TO CCS_APP;
GRANT SELECT, INSERT, UPDATE, DELETE ON expense_claim_allocation TO CCS_APP;
GRANT SELECT, INSERT ON approval_history TO CCS_APP;
GRANT SELECT ON account_code TO CCS_APP;
GRANT SELECT, INSERT ON journal_entry TO CCS_APP;
GRANT SELECT, INSERT ON journal_line TO CCS_APP;
GRANT SELECT, INSERT, UPDATE ON closing_run TO CCS_APP;
GRANT SELECT, INSERT ON allocation_result TO CCS_APP;
GRANT SELECT, INSERT ON card_bill TO CCS_APP;
GRANT SELECT, INSERT ON recon_result TO CCS_APP;
GRANT SELECT, INSERT, UPDATE ON payment_transfer TO CCS_APP;
GRANT SELECT, INSERT ON payment_transfer_history TO CCS_APP;
GRANT SELECT, INSERT, UPDATE, DELETE ON idempotency_record TO CCS_APP;
GRANT SELECT, INSERT, UPDATE ON outbox_message TO CCS_APP;
GRANT SELECT, INSERT, UPDATE ON department_budget TO CCS_APP;
GRANT SELECT, INSERT ON budget_transfer TO CCS_APP;

GRANT SELECT ON seq_member TO CCS_APP;
GRANT SELECT ON seq_corporate_card TO CCS_APP;
GRANT SELECT ON seq_card_transaction TO CCS_APP;
GRANT SELECT ON seq_expense_claim TO CCS_APP;
GRANT SELECT ON seq_expense_claim_item TO CCS_APP;
GRANT SELECT ON seq_expense_claim_allocation TO CCS_APP;
GRANT SELECT ON seq_approval_history TO CCS_APP;
GRANT SELECT ON seq_journal_entry TO CCS_APP;
GRANT SELECT ON seq_journal_line TO CCS_APP;
GRANT SELECT ON seq_closing_run TO CCS_APP;
GRANT SELECT ON seq_allocation_result TO CCS_APP;
GRANT SELECT ON seq_card_bill TO CCS_APP;
GRANT SELECT ON seq_recon_result TO CCS_APP;
GRANT SELECT ON seq_payment_transfer TO CCS_APP;
GRANT SELECT ON seq_payment_transfer_history TO CCS_APP;
GRANT SELECT ON seq_idempotency_record TO CCS_APP;
GRANT SELECT ON seq_outbox_message TO CCS_APP;
GRANT SELECT ON seq_budget_transfer TO CCS_APP;
