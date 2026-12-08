-- 로그인 5회 실패 잠금 및 사용자 감사 이력 (DEC-47)
-- 실행 계정: CCS_OWNER (Flyway)

ALTER TABLE member ADD (
    login_fail_count               NUMBER(2) DEFAULT 0 NOT NULL,
    locked_at                      TIMESTAMP
);
ALTER TABLE member ADD CONSTRAINT ck_member_login_fail_count CHECK (login_fail_count >= 0);
COMMENT ON COLUMN member.login_fail_count IS '로그인 실패 횟수';
COMMENT ON COLUMN member.locked_at IS '잠금 일시';

CREATE SEQUENCE seq_member_audit_history START WITH 1 INCREMENT BY 1 CACHE 20 NOCYCLE;

CREATE TABLE member_audit_history (
    audit_history_id               NUMBER(19) NOT NULL,
    event_type                     VARCHAR2(20) NOT NULL,
    target_member_id               NUMBER(19) NOT NULL,
    department_code                VARCHAR2(10),
    before_value                   VARCHAR2(200),
    after_value                    VARCHAR2(200),
    occurred_at                    TIMESTAMP NOT NULL,
    created_at                     TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    created_by                     VARCHAR2(50) NOT NULL,
    CONSTRAINT pk_member_audit_history PRIMARY KEY (audit_history_id),
    CONSTRAINT ck_member_audit_history_event_type CHECK (event_type IN ('ROLE_CHANGE','MANAGER_CHANGE','ACCOUNT_LOCK','ACCOUNT_UNLOCK'))
);

CREATE INDEX ix_member_audit_history_01 ON member_audit_history (target_member_id, occurred_at);
CREATE INDEX ix_member_audit_history_02 ON member_audit_history (department_code);

ALTER TABLE member_audit_history ADD CONSTRAINT fk_member_audit_history_target_member_id FOREIGN KEY (target_member_id) REFERENCES member (member_id);
ALTER TABLE member_audit_history ADD CONSTRAINT fk_member_audit_history_department_code FOREIGN KEY (department_code) REFERENCES department (department_code);

COMMENT ON TABLE member_audit_history IS '사용자 감사 이력';
COMMENT ON COLUMN member_audit_history.audit_history_id IS '감사 이력 ID';
COMMENT ON COLUMN member_audit_history.event_type IS '사건 구분';
COMMENT ON COLUMN member_audit_history.target_member_id IS '대상 사용자 ID';
COMMENT ON COLUMN member_audit_history.department_code IS '부서 코드';
COMMENT ON COLUMN member_audit_history.before_value IS '변경 전 값';
COMMENT ON COLUMN member_audit_history.after_value IS '변경 후 값';
COMMENT ON COLUMN member_audit_history.occurred_at IS '발생 일시';
COMMENT ON COLUMN member_audit_history.created_at IS '생성 일시';
COMMENT ON COLUMN member_audit_history.created_by IS '생성자';

GRANT SELECT, INSERT ON member_audit_history TO CCS_APP;
GRANT SELECT ON seq_member_audit_history TO CCS_APP;
