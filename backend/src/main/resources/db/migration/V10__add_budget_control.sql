-- 예산 통제: 결의 승인 때 부서 예산 차감, 반대 분개 때 복원 (DEC-46)
-- 실행 계정: CCS_OWNER (Flyway)

ALTER TABLE department_budget ADD (
    used_amount                    NUMBER(15) DEFAULT 0 NOT NULL
);
ALTER TABLE department_budget ADD CONSTRAINT ck_department_budget_used_amount CHECK (used_amount >= 0);
COMMENT ON COLUMN department_budget.used_amount IS '사용액';

CREATE SEQUENCE seq_budget_usage START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;

CREATE TABLE budget_usage (
    budget_usage_id                NUMBER(19) NOT NULL,
    journal_entry_id               NUMBER(19) NOT NULL,
    claim_id                       NUMBER(19) NOT NULL,
    department_code                VARCHAR2(10) NOT NULL,
    budget_month                   CHAR(6) NOT NULL,
    usage_type                     VARCHAR2(10) NOT NULL,
    usage_amount                   NUMBER(15) NOT NULL,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_budget_usage PRIMARY KEY (budget_usage_id),
    CONSTRAINT uk_budget_usage UNIQUE (journal_entry_id, department_code),
    CONSTRAINT ck_budget_usage_usage_type CHECK (usage_type IN ('USE','RESTORE')),
    CONSTRAINT ck_budget_usage_usage_amount CHECK (usage_amount > 0)
);
CREATE INDEX ix_budget_usage_01 ON budget_usage (department_code, budget_month);
CREATE INDEX ix_budget_usage_02 ON budget_usage (claim_id);
ALTER TABLE budget_usage ADD CONSTRAINT fk_budget_usage_journal_entry_id FOREIGN KEY (journal_entry_id) REFERENCES journal_entry (journal_entry_id);
ALTER TABLE budget_usage ADD CONSTRAINT fk_budget_usage_claim_id FOREIGN KEY (claim_id) REFERENCES expense_claim (claim_id);
ALTER TABLE budget_usage ADD CONSTRAINT fk_budget_usage_department_code FOREIGN KEY (department_code) REFERENCES department (department_code);
COMMENT ON TABLE budget_usage IS '부서 예산 사용 이력';
COMMENT ON COLUMN budget_usage.budget_usage_id IS '예산 사용 ID';
COMMENT ON COLUMN budget_usage.journal_entry_id IS '전표 ID';
COMMENT ON COLUMN budget_usage.claim_id IS '결의 ID';
COMMENT ON COLUMN budget_usage.department_code IS '부서 코드';
COMMENT ON COLUMN budget_usage.budget_month IS '예산월';
COMMENT ON COLUMN budget_usage.usage_type IS '사용 구분';
COMMENT ON COLUMN budget_usage.usage_amount IS '사용 금액';
COMMENT ON COLUMN budget_usage.created_at IS '생성 일시';
COMMENT ON COLUMN budget_usage.created_by IS '생성자';

-- 수정 불가: 사용액의 근거라 앱 계정은 SELECT, INSERT만
GRANT SELECT, INSERT ON budget_usage TO CCS_APP;
GRANT SELECT ON seq_budget_usage TO CCS_APP;
