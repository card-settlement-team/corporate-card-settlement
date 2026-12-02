-- 법인카드 정산 시스템 스키마 (v0.0.5, 2026-12-02)
-- 실행 계정: CCS_OWNER (Flyway). 테이블 정의서와 같은 모델에서 생성

CREATE SEQUENCE seq_member START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;
CREATE SEQUENCE seq_corporate_card START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;
CREATE SEQUENCE seq_card_transaction START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;
CREATE SEQUENCE seq_expense_claim START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;
CREATE SEQUENCE seq_expense_claim_item START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;
CREATE SEQUENCE seq_expense_claim_allocation START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;
CREATE SEQUENCE seq_approval_history START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;
CREATE SEQUENCE seq_journal_entry START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;
CREATE SEQUENCE seq_journal_line START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;
CREATE SEQUENCE seq_closing_run START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;
CREATE SEQUENCE seq_allocation_result START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;
CREATE SEQUENCE seq_card_bill START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;
CREATE SEQUENCE seq_recon_result START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;
CREATE SEQUENCE seq_payment_transfer START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;
CREATE SEQUENCE seq_payment_transfer_history START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;
CREATE SEQUENCE seq_idempotency_record START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;
CREATE SEQUENCE seq_outbox_message START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;
CREATE SEQUENCE seq_budget_transfer START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;

-- 부서
CREATE TABLE department (
    department_code                VARCHAR2(10) NOT NULL,
    department_name                VARCHAR2(50) NOT NULL,
    parent_department_code         VARCHAR2(10),
    manager_member_id              NUMBER(19),
    use_yn                         CHAR(1) DEFAULT 'Y' NOT NULL,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    updated_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    updated_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_department PRIMARY KEY (department_code),
    CONSTRAINT ck_department_use_yn CHECK (use_yn IN ('Y','N'))
);
CREATE INDEX ix_department_01 ON department (parent_department_code);
CREATE INDEX ix_department_02 ON department (manager_member_id);
COMMENT ON TABLE department IS '부서';
COMMENT ON COLUMN department.department_code IS '부서 코드';
COMMENT ON COLUMN department.department_name IS '부서명';
COMMENT ON COLUMN department.parent_department_code IS '상위 부서 코드';
COMMENT ON COLUMN department.manager_member_id IS '부서장 사용자 ID';
COMMENT ON COLUMN department.use_yn IS '사용 여부';
COMMENT ON COLUMN department.created_at IS '생성 일시';
COMMENT ON COLUMN department.created_by IS '생성자';
COMMENT ON COLUMN department.updated_at IS '수정 일시';
COMMENT ON COLUMN department.updated_by IS '수정자';

-- 사용자
CREATE TABLE member (
    member_id                      NUMBER(19) NOT NULL,
    login_id                       VARCHAR2(50) NOT NULL,
    password_hash                  VARCHAR2(100) NOT NULL,
    member_name                    VARCHAR2(50) NOT NULL,
    department_code                VARCHAR2(10) NOT NULL,
    position_name                  VARCHAR2(30) NOT NULL,
    use_yn                         CHAR(1) DEFAULT 'Y' NOT NULL,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    updated_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    updated_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_member PRIMARY KEY (member_id),
    CONSTRAINT uk_member UNIQUE (login_id),
    CONSTRAINT ck_member_use_yn CHECK (use_yn IN ('Y','N'))
);
CREATE INDEX ix_member_01 ON member (department_code);
COMMENT ON TABLE member IS '사용자';
COMMENT ON COLUMN member.member_id IS '사용자 ID';
COMMENT ON COLUMN member.login_id IS '로그인 ID';
COMMENT ON COLUMN member.password_hash IS '비밀번호 해시';
COMMENT ON COLUMN member.member_name IS '이름';
COMMENT ON COLUMN member.department_code IS '소속 부서 코드';
COMMENT ON COLUMN member.position_name IS '직책';
COMMENT ON COLUMN member.use_yn IS '사용 여부';
COMMENT ON COLUMN member.created_at IS '생성 일시';
COMMENT ON COLUMN member.created_by IS '생성자';
COMMENT ON COLUMN member.updated_at IS '수정 일시';
COMMENT ON COLUMN member.updated_by IS '수정자';

-- 사용자 권한
CREATE TABLE member_role (
    member_id                      NUMBER(19) NOT NULL,
    role_code                      VARCHAR2(20) NOT NULL,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_member_role PRIMARY KEY (member_id, role_code),
    CONSTRAINT ck_member_role_role_code CHECK (role_code IN ('EMPLOYEE','FINANCE','ADMIN'))
);
COMMENT ON TABLE member_role IS '사용자 권한';
COMMENT ON COLUMN member_role.member_id IS '사용자 ID';
COMMENT ON COLUMN member_role.role_code IS '권한 코드';
COMMENT ON COLUMN member_role.created_at IS '생성 일시';
COMMENT ON COLUMN member_role.created_by IS '생성자';

-- 카드사
CREATE TABLE card_company (
    card_company_code              VARCHAR2(10) NOT NULL,
    card_company_name              VARCHAR2(50) NOT NULL,
    settlement_bank_code           VARCHAR2(3) NOT NULL,
    settlement_account_no          VARCHAR2(20) NOT NULL,
    settlement_holder_name         VARCHAR2(50) NOT NULL,
    use_yn                         CHAR(1) DEFAULT 'Y' NOT NULL,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    updated_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    updated_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_card_company PRIMARY KEY (card_company_code),
    CONSTRAINT ck_card_company_use_yn CHECK (use_yn IN ('Y','N'))
);
COMMENT ON TABLE card_company IS '카드사';
COMMENT ON COLUMN card_company.card_company_code IS '카드사 코드';
COMMENT ON COLUMN card_company.card_company_name IS '카드사명';
COMMENT ON COLUMN card_company.settlement_bank_code IS '결제 은행 코드';
COMMENT ON COLUMN card_company.settlement_account_no IS '결제 계좌번호';
COMMENT ON COLUMN card_company.settlement_holder_name IS '결제 계좌 예금주';
COMMENT ON COLUMN card_company.use_yn IS '사용 여부';
COMMENT ON COLUMN card_company.created_at IS '생성 일시';
COMMENT ON COLUMN card_company.created_by IS '생성자';
COMMENT ON COLUMN card_company.updated_at IS '수정 일시';
COMMENT ON COLUMN card_company.updated_by IS '수정자';

-- 법인카드
CREATE TABLE corporate_card (
    card_id                        NUMBER(19) NOT NULL,
    card_company_code              VARCHAR2(10) NOT NULL,
    card_ref_no                    VARCHAR2(20) NOT NULL,
    card_no_last4                  CHAR(4) NOT NULL,
    holder_member_id               NUMBER(19) NOT NULL,
    department_code                VARCHAR2(10) NOT NULL,
    use_yn                         CHAR(1) DEFAULT 'Y' NOT NULL,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    updated_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    updated_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_corporate_card PRIMARY KEY (card_id),
    CONSTRAINT uk_corporate_card UNIQUE (card_company_code, card_ref_no),
    CONSTRAINT ck_corporate_card_use_yn CHECK (use_yn IN ('Y','N'))
);
CREATE INDEX ix_corporate_card_01 ON corporate_card (holder_member_id);
CREATE INDEX ix_corporate_card_02 ON corporate_card (department_code);
COMMENT ON TABLE corporate_card IS '법인카드';
COMMENT ON COLUMN corporate_card.card_id IS '카드 ID';
COMMENT ON COLUMN corporate_card.card_company_code IS '카드사 코드';
COMMENT ON COLUMN corporate_card.card_ref_no IS '카드사 카드 관리번호';
COMMENT ON COLUMN corporate_card.card_no_last4 IS '카드번호 뒷 4자리';
COMMENT ON COLUMN corporate_card.holder_member_id IS '소지자 사용자 ID';
COMMENT ON COLUMN corporate_card.department_code IS '소속 부서 코드';
COMMENT ON COLUMN corporate_card.use_yn IS '사용 여부';
COMMENT ON COLUMN corporate_card.created_at IS '생성 일시';
COMMENT ON COLUMN corporate_card.created_by IS '생성자';
COMMENT ON COLUMN corporate_card.updated_at IS '수정 일시';
COMMENT ON COLUMN corporate_card.updated_by IS '수정자';

-- 카드 거래 내역
CREATE TABLE card_transaction (
    card_transaction_id            NUMBER(19) NOT NULL,
    card_company_code              VARCHAR2(10) NOT NULL,
    approval_no                    VARCHAR2(20) NOT NULL,
    transaction_type               VARCHAR2(10) NOT NULL,
    card_id                        NUMBER(19) NOT NULL,
    transacted_at                  TIMESTAMP NOT NULL,
    total_amount                   NUMBER(15) NOT NULL,
    supply_amount                  NUMBER(15) NOT NULL,
    vat_amount                     NUMBER(15) NOT NULL,
    merchant_name                  VARCHAR2(100) NOT NULL,
    merchant_business_no           VARCHAR2(10),
    registered_at                  TIMESTAMP NOT NULL,
    received_at                    TIMESTAMP NOT NULL,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_card_transaction PRIMARY KEY (card_transaction_id),
    CONSTRAINT uk_card_transaction UNIQUE (card_company_code, approval_no, transaction_type),
    CONSTRAINT ck_card_transaction_transaction_type CHECK (transaction_type IN ('APPROVAL','CANCEL')),
    CONSTRAINT ck_card_transaction_total_amount CHECK (total_amount > 0),
    CONSTRAINT ck_card_transaction_supply_amount CHECK (supply_amount >= 0),
    CONSTRAINT ck_card_transaction_vat_amount CHECK (vat_amount >= 0),
    CONSTRAINT ck_card_transaction_amount CHECK (total_amount = supply_amount + vat_amount)
);
CREATE INDEX ix_card_transaction_01 ON card_transaction (card_id, transacted_at);
CREATE INDEX ix_card_transaction_02 ON card_transaction (registered_at);
COMMENT ON TABLE card_transaction IS '카드 거래 내역';
COMMENT ON COLUMN card_transaction.card_transaction_id IS '카드 거래 ID';
COMMENT ON COLUMN card_transaction.card_company_code IS '카드사 코드';
COMMENT ON COLUMN card_transaction.approval_no IS '승인번호';
COMMENT ON COLUMN card_transaction.transaction_type IS '승인·취소 구분';
COMMENT ON COLUMN card_transaction.card_id IS '카드 ID';
COMMENT ON COLUMN card_transaction.transacted_at IS '거래 일시';
COMMENT ON COLUMN card_transaction.total_amount IS '거래 금액';
COMMENT ON COLUMN card_transaction.supply_amount IS '공급가';
COMMENT ON COLUMN card_transaction.vat_amount IS '부가세';
COMMENT ON COLUMN card_transaction.merchant_name IS '가맹점명';
COMMENT ON COLUMN card_transaction.merchant_business_no IS '가맹점 사업자번호';
COMMENT ON COLUMN card_transaction.registered_at IS '카드사 등록 일시';
COMMENT ON COLUMN card_transaction.received_at IS '수신 일시';
COMMENT ON COLUMN card_transaction.created_at IS '생성 일시';
COMMENT ON COLUMN card_transaction.created_by IS '생성자';

-- 지출결의
CREATE TABLE expense_claim (
    claim_id                       NUMBER(19) NOT NULL,
    writer_member_id               NUMBER(19) NOT NULL,
    approver_member_id             NUMBER(19),
    claim_status                   VARCHAR2(20) DEFAULT 'DRAFT' NOT NULL,
    idempotency_key                VARCHAR2(64) NOT NULL,
    submitted_at                   TIMESTAMP,
    decided_at                     TIMESTAMP,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    updated_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    updated_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_expense_claim PRIMARY KEY (claim_id),
    CONSTRAINT uk_expense_claim UNIQUE (writer_member_id, idempotency_key),
    CONSTRAINT ck_expense_claim_claim_status CHECK (claim_status IN ('DRAFT','SUBMITTED','APPROVED','REJECTED'))
);
CREATE INDEX ix_expense_claim_01 ON expense_claim (approver_member_id, claim_status);
CREATE INDEX ix_expense_claim_02 ON expense_claim (claim_status);
COMMENT ON TABLE expense_claim IS '지출결의';
COMMENT ON COLUMN expense_claim.claim_id IS '결의 ID';
COMMENT ON COLUMN expense_claim.writer_member_id IS '작성자 사용자 ID';
COMMENT ON COLUMN expense_claim.approver_member_id IS '결재자 사용자 ID';
COMMENT ON COLUMN expense_claim.claim_status IS '결의 상태';
COMMENT ON COLUMN expense_claim.idempotency_key IS '생성 요청 멱등키';
COMMENT ON COLUMN expense_claim.submitted_at IS '최근 상신 일시';
COMMENT ON COLUMN expense_claim.decided_at IS '결재 일시';
COMMENT ON COLUMN expense_claim.created_at IS '생성 일시';
COMMENT ON COLUMN expense_claim.created_by IS '생성자';
COMMENT ON COLUMN expense_claim.updated_at IS '수정 일시';
COMMENT ON COLUMN expense_claim.updated_by IS '수정자';

-- 지출결의 항목
CREATE TABLE expense_claim_item (
    claim_item_id                  NUMBER(19) NOT NULL,
    claim_id                       NUMBER(19) NOT NULL,
    card_transaction_id            NUMBER(19) NOT NULL,
    account_code                   VARCHAR2(10),
    purpose                        VARCHAR2(200),
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    updated_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    updated_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_expense_claim_item PRIMARY KEY (claim_item_id),
    CONSTRAINT uk_expense_claim_item UNIQUE (card_transaction_id)
);
CREATE INDEX ix_expense_claim_item_01 ON expense_claim_item (claim_id);
CREATE INDEX ix_expense_claim_item_02 ON expense_claim_item (account_code);
COMMENT ON TABLE expense_claim_item IS '지출결의 항목';
COMMENT ON COLUMN expense_claim_item.claim_item_id IS '결의 항목 ID';
COMMENT ON COLUMN expense_claim_item.claim_id IS '결의 ID';
COMMENT ON COLUMN expense_claim_item.card_transaction_id IS '카드 거래 ID';
COMMENT ON COLUMN expense_claim_item.account_code IS '계정과목 코드';
COMMENT ON COLUMN expense_claim_item.purpose IS '용도';
COMMENT ON COLUMN expense_claim_item.created_at IS '생성 일시';
COMMENT ON COLUMN expense_claim_item.created_by IS '생성자';
COMMENT ON COLUMN expense_claim_item.updated_at IS '수정 일시';
COMMENT ON COLUMN expense_claim_item.updated_by IS '수정자';

-- 결의 부서 배부 비율
CREATE TABLE expense_claim_allocation (
    claim_allocation_id            NUMBER(19) NOT NULL,
    claim_id                       NUMBER(19) NOT NULL,
    department_code                VARCHAR2(10) NOT NULL,
    allocation_rate                NUMBER(3) NOT NULL,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    updated_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    updated_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_expense_claim_allocation PRIMARY KEY (claim_allocation_id),
    CONSTRAINT uk_expense_claim_allocation UNIQUE (claim_id, department_code),
    CONSTRAINT ck_expense_claim_allocation_allocation_rate CHECK (allocation_rate BETWEEN 1 AND 100)
);
CREATE INDEX ix_expense_claim_allocation_01 ON expense_claim_allocation (department_code);
COMMENT ON TABLE expense_claim_allocation IS '결의 부서 배부 비율';
COMMENT ON COLUMN expense_claim_allocation.claim_allocation_id IS '배부 비율 ID';
COMMENT ON COLUMN expense_claim_allocation.claim_id IS '결의 ID';
COMMENT ON COLUMN expense_claim_allocation.department_code IS '배부 부서 코드';
COMMENT ON COLUMN expense_claim_allocation.allocation_rate IS '배부 비율(%)';
COMMENT ON COLUMN expense_claim_allocation.created_at IS '생성 일시';
COMMENT ON COLUMN expense_claim_allocation.created_by IS '생성자';
COMMENT ON COLUMN expense_claim_allocation.updated_at IS '수정 일시';
COMMENT ON COLUMN expense_claim_allocation.updated_by IS '수정자';

-- 결재 이력
CREATE TABLE approval_history (
    approval_history_id            NUMBER(19) NOT NULL,
    claim_id                       NUMBER(19) NOT NULL,
    action_type                    VARCHAR2(10) NOT NULL,
    actor_member_id                NUMBER(19) NOT NULL,
    reason                         VARCHAR2(500),
    acted_at                       TIMESTAMP NOT NULL,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_approval_history PRIMARY KEY (approval_history_id),
    CONSTRAINT ck_approval_history_action_type CHECK (action_type IN ('SUBMIT','APPROVE','REJECT')),
    CONSTRAINT ck_approval_history_reason CHECK (action_type <> 'REJECT' OR reason IS NOT NULL)
);
CREATE INDEX ix_approval_history_01 ON approval_history (claim_id, acted_at);
CREATE INDEX ix_approval_history_02 ON approval_history (actor_member_id);
COMMENT ON TABLE approval_history IS '결재 이력';
COMMENT ON COLUMN approval_history.approval_history_id IS '결재 이력 ID';
COMMENT ON COLUMN approval_history.claim_id IS '결의 ID';
COMMENT ON COLUMN approval_history.action_type IS '처리 구분';
COMMENT ON COLUMN approval_history.actor_member_id IS '처리자 사용자 ID';
COMMENT ON COLUMN approval_history.reason IS '사유';
COMMENT ON COLUMN approval_history.acted_at IS '처리 일시';
COMMENT ON COLUMN approval_history.created_at IS '생성 일시';
COMMENT ON COLUMN approval_history.created_by IS '생성자';

-- 계정과목
CREATE TABLE account_code (
    account_code                   VARCHAR2(10) NOT NULL,
    account_name                   VARCHAR2(50) NOT NULL,
    account_type                   VARCHAR2(10) NOT NULL,
    use_yn                         CHAR(1) DEFAULT 'Y' NOT NULL,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    updated_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    updated_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_account_code PRIMARY KEY (account_code),
    CONSTRAINT ck_account_code_account_type CHECK (account_type IN ('ASSET','LIABILITY','EXPENSE')),
    CONSTRAINT ck_account_code_use_yn CHECK (use_yn IN ('Y','N'))
);
COMMENT ON TABLE account_code IS '계정과목';
COMMENT ON COLUMN account_code.account_code IS '계정과목 코드';
COMMENT ON COLUMN account_code.account_name IS '계정과목명';
COMMENT ON COLUMN account_code.account_type IS '계정 구분';
COMMENT ON COLUMN account_code.use_yn IS '사용 여부';
COMMENT ON COLUMN account_code.created_at IS '생성 일시';
COMMENT ON COLUMN account_code.created_by IS '생성자';
COMMENT ON COLUMN account_code.updated_at IS '수정 일시';
COMMENT ON COLUMN account_code.updated_by IS '수정자';

-- 전표
CREATE TABLE journal_entry (
    journal_entry_id               NUMBER(19) NOT NULL,
    entry_no                       VARCHAR2(20) NOT NULL,
    entry_type                     VARCHAR2(10) NOT NULL,
    entry_date                     DATE NOT NULL,
    accounting_month               CHAR(6) NOT NULL,
    source_claim_id                NUMBER(19) NOT NULL,
    original_entry_id              NUMBER(19),
    reversal_card_transaction_id   NUMBER(19),
    description                    VARCHAR2(200),
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_journal_entry PRIMARY KEY (journal_entry_id),
    CONSTRAINT uk_journal_entry_1 UNIQUE (entry_no),
    CONSTRAINT uk_journal_entry_2 UNIQUE (original_entry_id, reversal_card_transaction_id),
    CONSTRAINT ck_journal_entry_entry_type CHECK (entry_type IN ('NORMAL','REVERSAL')),
    CONSTRAINT ck_journal_entry_reversal CHECK ((entry_type = 'NORMAL' AND original_entry_id IS NULL AND reversal_card_transaction_id IS NULL) OR (entry_type = 'REVERSAL' AND original_entry_id IS NOT NULL AND reversal_card_transaction_id IS NOT NULL))
);
CREATE UNIQUE INDEX ux_journal_entry_claim_normal ON journal_entry (CASE WHEN entry_type = 'NORMAL' THEN source_claim_id END);
CREATE INDEX ix_journal_entry_01 ON journal_entry (accounting_month, journal_entry_id);
CREATE INDEX ix_journal_entry_02 ON journal_entry (source_claim_id);
CREATE INDEX ix_journal_entry_03 ON journal_entry (reversal_card_transaction_id);
COMMENT ON TABLE journal_entry IS '전표';
COMMENT ON COLUMN journal_entry.journal_entry_id IS '전표 ID';
COMMENT ON COLUMN journal_entry.entry_no IS '전표번호';
COMMENT ON COLUMN journal_entry.entry_type IS '전표 구분';
COMMENT ON COLUMN journal_entry.entry_date IS '전표일';
COMMENT ON COLUMN journal_entry.accounting_month IS '귀속월';
COMMENT ON COLUMN journal_entry.source_claim_id IS '출처 결의 ID';
COMMENT ON COLUMN journal_entry.original_entry_id IS '원 전표 ID';
COMMENT ON COLUMN journal_entry.reversal_card_transaction_id IS '취소 카드 거래 ID';
COMMENT ON COLUMN journal_entry.description IS '적요';
COMMENT ON COLUMN journal_entry.created_at IS '생성 일시';
COMMENT ON COLUMN journal_entry.created_by IS '생성자';

-- 분개 줄
CREATE TABLE journal_line (
    journal_line_id                NUMBER(19) NOT NULL,
    journal_entry_id               NUMBER(19) NOT NULL,
    line_no                        NUMBER(5) NOT NULL,
    account_code                   VARCHAR2(10) NOT NULL,
    debit_credit_type              CHAR(1) NOT NULL,
    amount                         NUMBER(15) NOT NULL,
    department_code                VARCHAR2(10) NOT NULL,
    card_company_code              VARCHAR2(10),
    card_transaction_id            NUMBER(19),
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_journal_line PRIMARY KEY (journal_line_id),
    CONSTRAINT uk_journal_line UNIQUE (journal_entry_id, line_no),
    CONSTRAINT ck_journal_line_debit_credit_type CHECK (debit_credit_type IN ('D','C')),
    CONSTRAINT ck_journal_line_amount CHECK (amount > 0)
);
CREATE INDEX ix_journal_line_01 ON journal_line (account_code, card_company_code);
CREATE INDEX ix_journal_line_02 ON journal_line (card_transaction_id);
COMMENT ON TABLE journal_line IS '분개 줄';
COMMENT ON COLUMN journal_line.journal_line_id IS '분개 줄 ID';
COMMENT ON COLUMN journal_line.journal_entry_id IS '전표 ID';
COMMENT ON COLUMN journal_line.line_no IS '줄 번호';
COMMENT ON COLUMN journal_line.account_code IS '계정과목 코드';
COMMENT ON COLUMN journal_line.debit_credit_type IS '차대 구분';
COMMENT ON COLUMN journal_line.amount IS '금액';
COMMENT ON COLUMN journal_line.department_code IS '부서 코드';
COMMENT ON COLUMN journal_line.card_company_code IS '거래처(카드사) 코드';
COMMENT ON COLUMN journal_line.card_transaction_id IS '카드 거래 ID';
COMMENT ON COLUMN journal_line.created_at IS '생성 일시';
COMMENT ON COLUMN journal_line.created_by IS '생성자';

-- 월 마감 실행
CREATE TABLE closing_run (
    closing_run_id                 NUMBER(19) NOT NULL,
    closing_month                  CHAR(6) NOT NULL,
    run_no                         NUMBER(5) NOT NULL,
    run_status                     VARCHAR2(10) NOT NULL,
    target_count                   NUMBER(10) DEFAULT 0 NOT NULL,
    processed_count                NUMBER(10) DEFAULT 0 NOT NULL,
    last_processed_entry_id        NUMBER(19),
    allocated_total_amount         NUMBER(15) DEFAULT 0 NOT NULL,
    job_execution_id               NUMBER(19),
    started_at                     TIMESTAMP NOT NULL,
    finished_at                    TIMESTAMP,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    updated_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    updated_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_closing_run PRIMARY KEY (closing_run_id),
    CONSTRAINT uk_closing_run UNIQUE (closing_month, run_no),
    CONSTRAINT ck_closing_run_run_status CHECK (run_status IN ('CLOSING','CONFIRMED','MISMATCH'))
);
CREATE UNIQUE INDEX ux_closing_run_active ON closing_run (CASE WHEN run_status IN ('CLOSING','CONFIRMED') THEN closing_month END);
COMMENT ON TABLE closing_run IS '월 마감 실행';
COMMENT ON COLUMN closing_run.closing_run_id IS '마감 실행 ID';
COMMENT ON COLUMN closing_run.closing_month IS '마감월';
COMMENT ON COLUMN closing_run.run_no IS '실행 회차';
COMMENT ON COLUMN closing_run.run_status IS '마감 상태';
COMMENT ON COLUMN closing_run.target_count IS '대상 전표 수';
COMMENT ON COLUMN closing_run.processed_count IS '처리 전표 수';
COMMENT ON COLUMN closing_run.last_processed_entry_id IS '마지막 처리 전표 ID';
COMMENT ON COLUMN closing_run.allocated_total_amount IS '배부 합계';
COMMENT ON COLUMN closing_run.job_execution_id IS '배치 실행 ID';
COMMENT ON COLUMN closing_run.started_at IS '시작 일시';
COMMENT ON COLUMN closing_run.finished_at IS '종료 일시';
COMMENT ON COLUMN closing_run.created_at IS '생성 일시';
COMMENT ON COLUMN closing_run.created_by IS '생성자';
COMMENT ON COLUMN closing_run.updated_at IS '수정 일시';
COMMENT ON COLUMN closing_run.updated_by IS '수정자';

-- 부서 배부 결과
CREATE TABLE allocation_result (
    allocation_result_id           NUMBER(19) NOT NULL,
    closing_month                  CHAR(6) NOT NULL,
    journal_entry_id               NUMBER(19) NOT NULL,
    department_code                VARCHAR2(10) NOT NULL,
    closing_run_id                 NUMBER(19) NOT NULL,
    base_amount                    NUMBER(15) NOT NULL,
    allocation_rate                NUMBER(3) NOT NULL,
    allocated_amount               NUMBER(15) NOT NULL,
    remainder_yn                   CHAR(1) DEFAULT 'N' NOT NULL,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_allocation_result PRIMARY KEY (allocation_result_id),
    CONSTRAINT uk_allocation_result UNIQUE (closing_month, journal_entry_id, department_code),
    CONSTRAINT ck_allocation_result_remainder_yn CHECK (remainder_yn IN ('Y','N'))
);
CREATE INDEX ix_allocation_result_01 ON allocation_result (closing_month, department_code);
CREATE INDEX ix_allocation_result_02 ON allocation_result (journal_entry_id);
CREATE INDEX ix_allocation_result_03 ON allocation_result (closing_run_id);
COMMENT ON TABLE allocation_result IS '부서 배부 결과';
COMMENT ON COLUMN allocation_result.allocation_result_id IS '배부 결과 ID';
COMMENT ON COLUMN allocation_result.closing_month IS '마감월';
COMMENT ON COLUMN allocation_result.journal_entry_id IS '전표 ID';
COMMENT ON COLUMN allocation_result.department_code IS '부서 코드';
COMMENT ON COLUMN allocation_result.closing_run_id IS '마감 실행 ID';
COMMENT ON COLUMN allocation_result.base_amount IS '배부 대상 금액';
COMMENT ON COLUMN allocation_result.allocation_rate IS '배부 비율(%)';
COMMENT ON COLUMN allocation_result.allocated_amount IS '배부 금액';
COMMENT ON COLUMN allocation_result.remainder_yn IS '끝전 가산 여부';
COMMENT ON COLUMN allocation_result.created_at IS '생성 일시';
COMMENT ON COLUMN allocation_result.created_by IS '생성자';

-- 카드사 월 청구 내역
CREATE TABLE card_bill (
    card_bill_id                   NUMBER(19) NOT NULL,
    closing_run_id                 NUMBER(19) NOT NULL,
    card_company_code              VARCHAR2(10) NOT NULL,
    billing_month                  CHAR(6) NOT NULL,
    bill_total_amount              NUMBER(15) NOT NULL,
    bill_count                     NUMBER(10) NOT NULL,
    received_at                    TIMESTAMP NOT NULL,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_card_bill PRIMARY KEY (card_bill_id),
    CONSTRAINT uk_card_bill UNIQUE (closing_run_id, card_company_code)
);
CREATE INDEX ix_card_bill_01 ON card_bill (card_company_code, billing_month);
COMMENT ON TABLE card_bill IS '카드사 월 청구 내역';
COMMENT ON COLUMN card_bill.card_bill_id IS '청구 내역 ID';
COMMENT ON COLUMN card_bill.closing_run_id IS '마감 실행 ID';
COMMENT ON COLUMN card_bill.card_company_code IS '카드사 코드';
COMMENT ON COLUMN card_bill.billing_month IS '청구 대상월';
COMMENT ON COLUMN card_bill.bill_total_amount IS '청구 총액';
COMMENT ON COLUMN card_bill.bill_count IS '청구 건수';
COMMENT ON COLUMN card_bill.received_at IS '수신 일시';
COMMENT ON COLUMN card_bill.created_at IS '생성 일시';
COMMENT ON COLUMN card_bill.created_by IS '생성자';

-- 대사 결과
CREATE TABLE recon_result (
    recon_result_id                NUMBER(19) NOT NULL,
    recon_type                     VARCHAR2(20) NOT NULL,
    base_key                       VARCHAR2(8) NOT NULL,
    run_no                         NUMBER(5) NOT NULL,
    recon_level                    VARCHAR2(10) NOT NULL,
    closing_run_id                 NUMBER(19),
    card_company_code              VARCHAR2(10),
    approval_no                    VARCHAR2(20),
    transaction_type               VARCHAR2(10),
    transfer_no                    VARCHAR2(30),
    expected_amount                NUMBER(15),
    actual_amount                  NUMBER(15),
    difference_amount              NUMBER(15),
    expected_count                 NUMBER(10),
    actual_count                   NUMBER(10),
    expected_status                VARCHAR2(20),
    actual_status                  VARCHAR2(20),
    match_yn                       CHAR(1) NOT NULL,
    mismatch_reason                VARCHAR2(20),
    reconciled_at                  TIMESTAMP NOT NULL,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_recon_result PRIMARY KEY (recon_result_id),
    CONSTRAINT uk_recon_result UNIQUE (recon_type, base_key, run_no, recon_level, card_company_code, approval_no, transaction_type, transfer_no),
    CONSTRAINT ck_recon_result_recon_type CHECK (recon_type IN ('CARD_BILL','BANK_TRANSFER')),
    CONSTRAINT ck_recon_result_recon_level CHECK (recon_level IN ('SUMMARY','DETAIL')),
    CONSTRAINT ck_recon_result_match_yn CHECK (match_yn IN ('Y','N')),
    CONSTRAINT ck_recon_result_mismatch_reason CHECK (mismatch_reason IN ('AMOUNT_DIFF','COUNT_DIFF','STATUS_DIFF','ONLY_OURS','ONLY_EXTERNAL'))
);
CREATE INDEX ix_recon_result_01 ON recon_result (recon_type, base_key, run_no);
CREATE INDEX ix_recon_result_02 ON recon_result (closing_run_id);
COMMENT ON TABLE recon_result IS '대사 결과';
COMMENT ON COLUMN recon_result.recon_result_id IS '대사 결과 ID';
COMMENT ON COLUMN recon_result.recon_type IS '대사 구분';
COMMENT ON COLUMN recon_result.base_key IS '대사 기준';
COMMENT ON COLUMN recon_result.run_no IS '대사 회차';
COMMENT ON COLUMN recon_result.recon_level IS '대사 단계';
COMMENT ON COLUMN recon_result.closing_run_id IS '마감 실행 ID';
COMMENT ON COLUMN recon_result.card_company_code IS '카드사 코드';
COMMENT ON COLUMN recon_result.approval_no IS '승인번호';
COMMENT ON COLUMN recon_result.transaction_type IS '승인·취소 구분';
COMMENT ON COLUMN recon_result.transfer_no IS '이체번호';
COMMENT ON COLUMN recon_result.expected_amount IS '우리 금액';
COMMENT ON COLUMN recon_result.actual_amount IS '외부 금액';
COMMENT ON COLUMN recon_result.difference_amount IS '차이 금액';
COMMENT ON COLUMN recon_result.expected_count IS '우리 건수';
COMMENT ON COLUMN recon_result.actual_count IS '외부 건수';
COMMENT ON COLUMN recon_result.expected_status IS '우리 상태';
COMMENT ON COLUMN recon_result.actual_status IS '외부 상태';
COMMENT ON COLUMN recon_result.match_yn IS '일치 여부';
COMMENT ON COLUMN recon_result.mismatch_reason IS '불일치 사유';
COMMENT ON COLUMN recon_result.reconciled_at IS '대사 일시';
COMMENT ON COLUMN recon_result.created_at IS '생성 일시';
COMMENT ON COLUMN recon_result.created_by IS '생성자';

-- 카드 대금 이체
CREATE TABLE payment_transfer (
    payment_transfer_id            NUMBER(19) NOT NULL,
    transfer_no                    VARCHAR2(30) NOT NULL,
    card_company_code              VARCHAR2(10) NOT NULL,
    billing_month                  CHAR(6) NOT NULL,
    card_bill_id                   NUMBER(19) NOT NULL,
    closing_run_id                 NUMBER(19) NOT NULL,
    transfer_amount                NUMBER(15) NOT NULL,
    withdraw_bank_code             VARCHAR2(3) NOT NULL,
    withdraw_account_no            VARCHAR2(20) NOT NULL,
    deposit_bank_code              VARCHAR2(3) NOT NULL,
    deposit_account_no             VARCHAR2(20) NOT NULL,
    deposit_holder_name            VARCHAR2(50) NOT NULL,
    transfer_status                VARCHAR2(20) DEFAULT 'PENDING' NOT NULL,
    inquiry_count                  NUMBER(2) DEFAULT 0 NOT NULL,
    next_inquiry_at                TIMESTAMP,
    last_inquiry_at                TIMESTAMP,
    requested_at                   TIMESTAMP,
    completed_at                   TIMESTAMP,
    bank_transaction_no            VARCHAR2(30),
    bank_result_code               VARCHAR2(20),
    bank_result_message            VARCHAR2(200),
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    updated_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    updated_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_payment_transfer PRIMARY KEY (payment_transfer_id),
    CONSTRAINT uk_payment_transfer_1 UNIQUE (transfer_no),
    CONSTRAINT uk_payment_transfer_2 UNIQUE (card_company_code, billing_month),
    CONSTRAINT ck_payment_transfer_transfer_amount CHECK (transfer_amount > 0),
    CONSTRAINT ck_payment_transfer_transfer_status CHECK (transfer_status IN ('PENDING','REQUESTED','PROCESSING','DONE','FAILED','MANUAL_CHECK')),
    CONSTRAINT ck_payment_transfer_inquiry_count CHECK (inquiry_count >= 0)
);
CREATE INDEX ix_payment_transfer_01 ON payment_transfer (transfer_status, next_inquiry_at);
CREATE INDEX ix_payment_transfer_02 ON payment_transfer (card_bill_id);
CREATE INDEX ix_payment_transfer_03 ON payment_transfer (closing_run_id);
COMMENT ON TABLE payment_transfer IS '카드 대금 이체';
COMMENT ON COLUMN payment_transfer.payment_transfer_id IS '이체 ID';
COMMENT ON COLUMN payment_transfer.transfer_no IS '이체번호';
COMMENT ON COLUMN payment_transfer.card_company_code IS '카드사 코드';
COMMENT ON COLUMN payment_transfer.billing_month IS '청구 대상월';
COMMENT ON COLUMN payment_transfer.card_bill_id IS '청구 내역 ID';
COMMENT ON COLUMN payment_transfer.closing_run_id IS '확정 마감 실행 ID';
COMMENT ON COLUMN payment_transfer.transfer_amount IS '이체 금액';
COMMENT ON COLUMN payment_transfer.withdraw_bank_code IS '출금 은행 코드';
COMMENT ON COLUMN payment_transfer.withdraw_account_no IS '출금 계좌번호';
COMMENT ON COLUMN payment_transfer.deposit_bank_code IS '입금 은행 코드';
COMMENT ON COLUMN payment_transfer.deposit_account_no IS '입금 계좌번호';
COMMENT ON COLUMN payment_transfer.deposit_holder_name IS '입금 예금주';
COMMENT ON COLUMN payment_transfer.transfer_status IS '이체 상태';
COMMENT ON COLUMN payment_transfer.inquiry_count IS '재조회 횟수';
COMMENT ON COLUMN payment_transfer.next_inquiry_at IS '다음 재조회 일시';
COMMENT ON COLUMN payment_transfer.last_inquiry_at IS '마지막 재조회 일시';
COMMENT ON COLUMN payment_transfer.requested_at IS '요청 일시';
COMMENT ON COLUMN payment_transfer.completed_at IS '완료 일시';
COMMENT ON COLUMN payment_transfer.bank_transaction_no IS '은행 거래번호';
COMMENT ON COLUMN payment_transfer.bank_result_code IS '은행 결과 코드';
COMMENT ON COLUMN payment_transfer.bank_result_message IS '은행 결과 메시지';
COMMENT ON COLUMN payment_transfer.created_at IS '생성 일시';
COMMENT ON COLUMN payment_transfer.created_by IS '생성자';
COMMENT ON COLUMN payment_transfer.updated_at IS '수정 일시';
COMMENT ON COLUMN payment_transfer.updated_by IS '수정자';

-- 카드 대금 이체 이력
CREATE TABLE payment_transfer_history (
    transfer_history_id            NUMBER(19) NOT NULL,
    payment_transfer_id            NUMBER(19) NOT NULL,
    event_type                     VARCHAR2(20) NOT NULL,
    from_status                    VARCHAR2(20),
    to_status                      VARCHAR2(20) NOT NULL,
    inquiry_seq                    NUMBER(2),
    http_status                    NUMBER(3),
    bank_result_code               VARCHAR2(20),
    detail_message                 VARCHAR2(500),
    trace_id                       VARCHAR2(64),
    occurred_at                    TIMESTAMP NOT NULL,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_payment_transfer_history PRIMARY KEY (transfer_history_id),
    CONSTRAINT ck_payment_transfer_history_event_type CHECK (event_type IN ('CREATE','REQUEST','RESPONSE','TIMEOUT','INQUIRY','RESEND','MANUAL_INQUIRY','MANUAL_CHECK'))
);
CREATE INDEX ix_payment_transfer_history_01 ON payment_transfer_history (payment_transfer_id, occurred_at);
COMMENT ON TABLE payment_transfer_history IS '카드 대금 이체 이력';
COMMENT ON COLUMN payment_transfer_history.transfer_history_id IS '이체 이력 ID';
COMMENT ON COLUMN payment_transfer_history.payment_transfer_id IS '이체 ID';
COMMENT ON COLUMN payment_transfer_history.event_type IS '사건 구분';
COMMENT ON COLUMN payment_transfer_history.from_status IS '이전 상태';
COMMENT ON COLUMN payment_transfer_history.to_status IS '이후 상태';
COMMENT ON COLUMN payment_transfer_history.inquiry_seq IS '재조회 차수';
COMMENT ON COLUMN payment_transfer_history.http_status IS 'HTTP 상태';
COMMENT ON COLUMN payment_transfer_history.bank_result_code IS '은행 결과 코드';
COMMENT ON COLUMN payment_transfer_history.detail_message IS '상세';
COMMENT ON COLUMN payment_transfer_history.trace_id IS '추적 ID';
COMMENT ON COLUMN payment_transfer_history.occurred_at IS '발생 일시';
COMMENT ON COLUMN payment_transfer_history.created_at IS '생성 일시';
COMMENT ON COLUMN payment_transfer_history.created_by IS '생성자';

-- 요청 멱등 기록
CREATE TABLE idempotency_record (
    idempotency_record_id          NUMBER(19) NOT NULL,
    member_id                      NUMBER(19) NOT NULL,
    idempotency_key                VARCHAR2(64) NOT NULL,
    request_method                 VARCHAR2(10) NOT NULL,
    request_path                   VARCHAR2(200) NOT NULL,
    request_hash                   CHAR(64) NOT NULL,
    process_status                 VARCHAR2(20) NOT NULL,
    response_status                NUMBER(3),
    response_body                  CLOB,
    processing_started_at          TIMESTAMP NOT NULL,
    completed_at                   TIMESTAMP,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    updated_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    updated_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_idempotency_record PRIMARY KEY (idempotency_record_id),
    CONSTRAINT uk_idempotency_record UNIQUE (member_id, idempotency_key),
    CONSTRAINT ck_idempotency_record_process_status CHECK (process_status IN ('IN_PROGRESS','COMPLETED'))
);
COMMENT ON TABLE idempotency_record IS '요청 멱등 기록';
COMMENT ON COLUMN idempotency_record.idempotency_record_id IS '멱등 기록 ID';
COMMENT ON COLUMN idempotency_record.member_id IS '요청 사용자 ID';
COMMENT ON COLUMN idempotency_record.idempotency_key IS '멱등키';
COMMENT ON COLUMN idempotency_record.request_method IS '요청 메서드';
COMMENT ON COLUMN idempotency_record.request_path IS '요청 경로';
COMMENT ON COLUMN idempotency_record.request_hash IS '요청 해시';
COMMENT ON COLUMN idempotency_record.process_status IS '처리 상태';
COMMENT ON COLUMN idempotency_record.response_status IS '응답 HTTP 상태';
COMMENT ON COLUMN idempotency_record.response_body IS '응답 본문';
COMMENT ON COLUMN idempotency_record.processing_started_at IS '처리 시작 일시';
COMMENT ON COLUMN idempotency_record.completed_at IS '완료 일시';
COMMENT ON COLUMN idempotency_record.created_at IS '생성 일시';
COMMENT ON COLUMN idempotency_record.created_by IS '생성자';
COMMENT ON COLUMN idempotency_record.updated_at IS '수정 일시';
COMMENT ON COLUMN idempotency_record.updated_by IS '수정자';

-- ERP 전송 아웃박스 (선택)
CREATE TABLE outbox_message (
    outbox_message_id              NUMBER(19) NOT NULL,
    journal_entry_id               NUMBER(19) NOT NULL,
    entry_no                       VARCHAR2(20) NOT NULL,
    payload                        CLOB NOT NULL,
    send_status                    VARCHAR2(20) DEFAULT 'PENDING' NOT NULL,
    retry_count                    NUMBER(3) DEFAULT 0 NOT NULL,
    next_retry_at                  TIMESTAMP,
    sent_at                        TIMESTAMP,
    last_error_message             VARCHAR2(500),
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    updated_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    updated_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_outbox_message PRIMARY KEY (outbox_message_id),
    CONSTRAINT uk_outbox_message UNIQUE (journal_entry_id),
    CONSTRAINT ck_outbox_message_send_status CHECK (send_status IN ('PENDING','SENT','RETRY_WAIT'))
);
CREATE INDEX ix_outbox_message_01 ON outbox_message (send_status, next_retry_at);
COMMENT ON TABLE outbox_message IS 'ERP 전송 아웃박스';
COMMENT ON COLUMN outbox_message.outbox_message_id IS '아웃박스 ID';
COMMENT ON COLUMN outbox_message.journal_entry_id IS '전표 ID';
COMMENT ON COLUMN outbox_message.entry_no IS '전표번호';
COMMENT ON COLUMN outbox_message.payload IS '전송 본문';
COMMENT ON COLUMN outbox_message.send_status IS '전송 상태';
COMMENT ON COLUMN outbox_message.retry_count IS '재시도 횟수';
COMMENT ON COLUMN outbox_message.next_retry_at IS '다음 재시도 일시';
COMMENT ON COLUMN outbox_message.sent_at IS '전송 일시';
COMMENT ON COLUMN outbox_message.last_error_message IS '마지막 오류';
COMMENT ON COLUMN outbox_message.created_at IS '생성 일시';
COMMENT ON COLUMN outbox_message.created_by IS '생성자';
COMMENT ON COLUMN outbox_message.updated_at IS '수정 일시';
COMMENT ON COLUMN outbox_message.updated_by IS '수정자';

-- 부서 월 예산 (선택)
CREATE TABLE department_budget (
    department_code                VARCHAR2(10) NOT NULL,
    budget_month                   CHAR(6) NOT NULL,
    budget_amount                  NUMBER(15) NOT NULL,
    balance_amount                 NUMBER(15) NOT NULL,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    updated_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    updated_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_department_budget PRIMARY KEY (department_code, budget_month),
    CONSTRAINT ck_department_budget_budget_amount CHECK (budget_amount >= 0),
    CONSTRAINT ck_department_budget_balance_amount CHECK (balance_amount >= 0)
);
COMMENT ON TABLE department_budget IS '부서 월 예산';
COMMENT ON COLUMN department_budget.department_code IS '부서 코드';
COMMENT ON COLUMN department_budget.budget_month IS '예산월';
COMMENT ON COLUMN department_budget.budget_amount IS '예산액';
COMMENT ON COLUMN department_budget.balance_amount IS '잔액';
COMMENT ON COLUMN department_budget.created_at IS '생성 일시';
COMMENT ON COLUMN department_budget.created_by IS '생성자';
COMMENT ON COLUMN department_budget.updated_at IS '수정 일시';
COMMENT ON COLUMN department_budget.updated_by IS '수정자';

-- 부서 예산 이동 (선택)
CREATE TABLE budget_transfer (
    budget_transfer_id             NUMBER(19) NOT NULL,
    budget_month                   CHAR(6) NOT NULL,
    from_department_code           VARCHAR2(10) NOT NULL,
    to_department_code             VARCHAR2(10) NOT NULL,
    transfer_amount                NUMBER(15) NOT NULL,
    transferred_at                 TIMESTAMP NOT NULL,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_budget_transfer PRIMARY KEY (budget_transfer_id),
    CONSTRAINT ck_budget_transfer_transfer_amount CHECK (transfer_amount > 0),
    CONSTRAINT ck_budget_transfer_dept CHECK (from_department_code <> to_department_code)
);
CREATE INDEX ix_budget_transfer_01 ON budget_transfer (budget_month, from_department_code);
CREATE INDEX ix_budget_transfer_02 ON budget_transfer (to_department_code);
COMMENT ON TABLE budget_transfer IS '부서 예산 이동';
COMMENT ON COLUMN budget_transfer.budget_transfer_id IS '예산 이동 ID';
COMMENT ON COLUMN budget_transfer.budget_month IS '예산월';
COMMENT ON COLUMN budget_transfer.from_department_code IS '보내는 부서 코드';
COMMENT ON COLUMN budget_transfer.to_department_code IS '받는 부서 코드';
COMMENT ON COLUMN budget_transfer.transfer_amount IS '이동 금액';
COMMENT ON COLUMN budget_transfer.transferred_at IS '이동 일시';
COMMENT ON COLUMN budget_transfer.created_at IS '생성 일시';
COMMENT ON COLUMN budget_transfer.created_by IS '생성자';

-- 외래 키: 테이블을 모두 만든 뒤 추가(department ↔ member 상호 참조)
ALTER TABLE department ADD CONSTRAINT fk_department_parent_department_code FOREIGN KEY (parent_department_code) REFERENCES department (department_code);
ALTER TABLE department ADD CONSTRAINT fk_department_manager_member_id FOREIGN KEY (manager_member_id) REFERENCES member (member_id);
ALTER TABLE member ADD CONSTRAINT fk_member_department_code FOREIGN KEY (department_code) REFERENCES department (department_code);
ALTER TABLE member_role ADD CONSTRAINT fk_member_role_member_id FOREIGN KEY (member_id) REFERENCES member (member_id);
ALTER TABLE corporate_card ADD CONSTRAINT fk_corporate_card_card_company_code FOREIGN KEY (card_company_code) REFERENCES card_company (card_company_code);
ALTER TABLE corporate_card ADD CONSTRAINT fk_corporate_card_holder_member_id FOREIGN KEY (holder_member_id) REFERENCES member (member_id);
ALTER TABLE corporate_card ADD CONSTRAINT fk_corporate_card_department_code FOREIGN KEY (department_code) REFERENCES department (department_code);
ALTER TABLE card_transaction ADD CONSTRAINT fk_card_transaction_card_company_code FOREIGN KEY (card_company_code) REFERENCES card_company (card_company_code);
ALTER TABLE card_transaction ADD CONSTRAINT fk_card_transaction_card_id FOREIGN KEY (card_id) REFERENCES corporate_card (card_id);
ALTER TABLE expense_claim ADD CONSTRAINT fk_expense_claim_writer_member_id FOREIGN KEY (writer_member_id) REFERENCES member (member_id);
ALTER TABLE expense_claim ADD CONSTRAINT fk_expense_claim_approver_member_id FOREIGN KEY (approver_member_id) REFERENCES member (member_id);
ALTER TABLE expense_claim_item ADD CONSTRAINT fk_expense_claim_item_claim_id FOREIGN KEY (claim_id) REFERENCES expense_claim (claim_id);
ALTER TABLE expense_claim_item ADD CONSTRAINT fk_expense_claim_item_card_transaction_id FOREIGN KEY (card_transaction_id) REFERENCES card_transaction (card_transaction_id);
ALTER TABLE expense_claim_item ADD CONSTRAINT fk_expense_claim_item_account_code FOREIGN KEY (account_code) REFERENCES account_code (account_code);
ALTER TABLE expense_claim_allocation ADD CONSTRAINT fk_expense_claim_allocation_claim_id FOREIGN KEY (claim_id) REFERENCES expense_claim (claim_id);
ALTER TABLE expense_claim_allocation ADD CONSTRAINT fk_expense_claim_allocation_department_code FOREIGN KEY (department_code) REFERENCES department (department_code);
ALTER TABLE approval_history ADD CONSTRAINT fk_approval_history_claim_id FOREIGN KEY (claim_id) REFERENCES expense_claim (claim_id);
ALTER TABLE approval_history ADD CONSTRAINT fk_approval_history_actor_member_id FOREIGN KEY (actor_member_id) REFERENCES member (member_id);
ALTER TABLE journal_entry ADD CONSTRAINT fk_journal_entry_source_claim_id FOREIGN KEY (source_claim_id) REFERENCES expense_claim (claim_id);
ALTER TABLE journal_entry ADD CONSTRAINT fk_journal_entry_original_entry_id FOREIGN KEY (original_entry_id) REFERENCES journal_entry (journal_entry_id);
ALTER TABLE journal_entry ADD CONSTRAINT fk_journal_entry_reversal_card_transaction_id FOREIGN KEY (reversal_card_transaction_id) REFERENCES card_transaction (card_transaction_id);
ALTER TABLE journal_line ADD CONSTRAINT fk_journal_line_journal_entry_id FOREIGN KEY (journal_entry_id) REFERENCES journal_entry (journal_entry_id);
ALTER TABLE journal_line ADD CONSTRAINT fk_journal_line_account_code FOREIGN KEY (account_code) REFERENCES account_code (account_code);
ALTER TABLE journal_line ADD CONSTRAINT fk_journal_line_department_code FOREIGN KEY (department_code) REFERENCES department (department_code);
ALTER TABLE journal_line ADD CONSTRAINT fk_journal_line_card_company_code FOREIGN KEY (card_company_code) REFERENCES card_company (card_company_code);
ALTER TABLE journal_line ADD CONSTRAINT fk_journal_line_card_transaction_id FOREIGN KEY (card_transaction_id) REFERENCES card_transaction (card_transaction_id);
ALTER TABLE allocation_result ADD CONSTRAINT fk_allocation_result_journal_entry_id FOREIGN KEY (journal_entry_id) REFERENCES journal_entry (journal_entry_id);
ALTER TABLE allocation_result ADD CONSTRAINT fk_allocation_result_department_code FOREIGN KEY (department_code) REFERENCES department (department_code);
ALTER TABLE allocation_result ADD CONSTRAINT fk_allocation_result_closing_run_id FOREIGN KEY (closing_run_id) REFERENCES closing_run (closing_run_id);
ALTER TABLE card_bill ADD CONSTRAINT fk_card_bill_closing_run_id FOREIGN KEY (closing_run_id) REFERENCES closing_run (closing_run_id);
ALTER TABLE card_bill ADD CONSTRAINT fk_card_bill_card_company_code FOREIGN KEY (card_company_code) REFERENCES card_company (card_company_code);
ALTER TABLE recon_result ADD CONSTRAINT fk_recon_result_closing_run_id FOREIGN KEY (closing_run_id) REFERENCES closing_run (closing_run_id);
ALTER TABLE recon_result ADD CONSTRAINT fk_recon_result_card_company_code FOREIGN KEY (card_company_code) REFERENCES card_company (card_company_code);
ALTER TABLE payment_transfer ADD CONSTRAINT fk_payment_transfer_card_company_code FOREIGN KEY (card_company_code) REFERENCES card_company (card_company_code);
ALTER TABLE payment_transfer ADD CONSTRAINT fk_payment_transfer_card_bill_id FOREIGN KEY (card_bill_id) REFERENCES card_bill (card_bill_id);
ALTER TABLE payment_transfer ADD CONSTRAINT fk_payment_transfer_closing_run_id FOREIGN KEY (closing_run_id) REFERENCES closing_run (closing_run_id);
ALTER TABLE payment_transfer_history ADD CONSTRAINT fk_payment_transfer_history_payment_transfer_id FOREIGN KEY (payment_transfer_id) REFERENCES payment_transfer (payment_transfer_id);
ALTER TABLE idempotency_record ADD CONSTRAINT fk_idempotency_record_member_id FOREIGN KEY (member_id) REFERENCES member (member_id);
ALTER TABLE outbox_message ADD CONSTRAINT fk_outbox_message_journal_entry_id FOREIGN KEY (journal_entry_id) REFERENCES journal_entry (journal_entry_id);
ALTER TABLE department_budget ADD CONSTRAINT fk_department_budget_department_code FOREIGN KEY (department_code) REFERENCES department (department_code);
ALTER TABLE budget_transfer ADD CONSTRAINT fk_budget_transfer_from_department_code FOREIGN KEY (from_department_code) REFERENCES department (department_code);
ALTER TABLE budget_transfer ADD CONSTRAINT fk_budget_transfer_to_department_code FOREIGN KEY (to_department_code) REFERENCES department (department_code);
