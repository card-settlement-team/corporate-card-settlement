-- 이체 2인 승인: 등록자와 다른 재무 담당자가 승인해야 은행으로 나감
ALTER TABLE payment_transfer ADD (
    approved_by                    VARCHAR2(50),
    approved_at                    TIMESTAMP
);
-- 이미 은행에 요청한 개발 DB 행은 승인자를 MIGRATION으로 채운 뒤 CHECK 추가(CI의 빈 DB는 0행)
UPDATE payment_transfer SET approved_by = 'MIGRATION', approved_at = requested_at WHERE transfer_status <> 'PENDING';
ALTER TABLE payment_transfer ADD CONSTRAINT ck_payment_transfer_approver CHECK (approved_by IS NULL OR approved_by <> created_by);
ALTER TABLE payment_transfer ADD CONSTRAINT ck_payment_transfer_approved CHECK (transfer_status = 'PENDING' OR approved_by IS NOT NULL);
COMMENT ON COLUMN payment_transfer.approved_by IS '승인자';
COMMENT ON COLUMN payment_transfer.approved_at IS '승인 일시';
-- 등록 뒤 금액, 계좌가 바뀌면 승인자가 본 이체와 은행에 나가는 이체가 달라짐. 앱 계정은 상태, 재조회, 승인, 은행 결과 컬럼만 UPDATE
REVOKE UPDATE ON payment_transfer FROM CCS_APP;
GRANT UPDATE (transfer_status, inquiry_count, next_inquiry_at, last_inquiry_at, approved_by, approved_at, requested_at,
              completed_at, bank_transaction_no, bank_result_code, bank_result_message, updated_at, updated_by)
    ON payment_transfer TO CCS_APP;
