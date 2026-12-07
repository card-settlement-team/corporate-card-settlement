CREATE TABLE card_company (
    card_company_code  VARCHAR(10)  PRIMARY KEY,
    card_company_name  VARCHAR(50)  NOT NULL
);

-- 메인 서버 V3__insert_reference_data.sql 공유 기준 데이터와 일치
INSERT INTO card_company (card_company_code, card_company_name) VALUES ('C01', '모의카드사 A');
INSERT INTO card_company (card_company_code, card_company_name) VALUES ('C02', '모의카드사 B');

CREATE TABLE mock_card (
    card_id            BIGSERIAL    PRIMARY KEY,
    card_company_code  VARCHAR(10)  NOT NULL REFERENCES card_company (card_company_code),
    card_ref_no        VARCHAR(20)  NOT NULL,
    card_no_last4      CHAR(4)      NOT NULL,
    holder_name        VARCHAR(50),
    use_yn             CHAR(1)      NOT NULL DEFAULT 'Y',
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_mock_card_ref UNIQUE (card_company_code, card_ref_no),
    CONSTRAINT ck_mock_card_use_yn CHECK (use_yn IN ('Y', 'N'))
);

CREATE TABLE mock_card_transaction (
    transaction_id        BIGSERIAL       PRIMARY KEY,
    card_company_code     VARCHAR(10)     NOT NULL REFERENCES card_company (card_company_code),
    approval_no           VARCHAR(20)     NOT NULL,
    transaction_type      VARCHAR(10)     NOT NULL,
    card_ref_no           VARCHAR(20)     NOT NULL,
    card_no_last4         CHAR(4)         NOT NULL,
    transacted_at         TIMESTAMPTZ     NOT NULL,
    total_amount          NUMERIC(15, 0)  NOT NULL,
    supply_amount         NUMERIC(15, 0)  NOT NULL,
    vat_amount            NUMERIC(15, 0)  NOT NULL,
    merchant_name         VARCHAR(100)    NOT NULL,
    merchant_business_no  VARCHAR(10),
    registered_at         TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_mock_card_tx UNIQUE (card_company_code, approval_no, transaction_type),
    CONSTRAINT ck_mock_card_tx_type CHECK (transaction_type IN ('APPROVAL', 'CANCEL')),
    CONSTRAINT ck_mock_card_tx_total CHECK (total_amount > 0),
    CONSTRAINT ck_mock_card_tx_supply CHECK (supply_amount >= 0),
    CONSTRAINT ck_mock_card_tx_vat CHECK (vat_amount >= 0),
    CONSTRAINT ck_mock_card_tx_amount_sum CHECK (total_amount = supply_amount + vat_amount)
);

CREATE INDEX ix_mock_card_tx_month_company
    ON mock_card_transaction (transacted_at, card_company_code, approval_no, transaction_type);

CREATE TABLE card_sim_mode (
    id                        SMALLINT        PRIMARY KEY,
    mode                      VARCHAR(20)     NOT NULL,
    diff_amount               NUMERIC(15, 0)  NOT NULL DEFAULT 0,
    target_card_company_code  VARCHAR(10),
    target_approval_no        VARCHAR(20),
    updated_at                TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_card_sim_mode_singleton CHECK (id = 1),
    CONSTRAINT ck_card_sim_mode_value CHECK (mode IN ('NORMAL', 'WRONG_BILL'))
);

INSERT INTO card_sim_mode (id, mode, diff_amount, updated_at)
VALUES (1, 'NORMAL', 0, NOW());
