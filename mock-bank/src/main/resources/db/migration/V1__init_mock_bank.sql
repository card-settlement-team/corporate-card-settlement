CREATE SEQUENCE seq_bank_tx_no START WITH 1 INCREMENT BY 1;

CREATE TABLE bank_transfer (
    transfer_id          BIGSERIAL       PRIMARY KEY,
    transfer_no          VARCHAR(50)     NOT NULL,
    idempotency_key      VARCHAR(64)     NOT NULL,
    request_hash         VARCHAR(64)     NOT NULL,
    withdraw_bank_code   VARCHAR(10)     NOT NULL,
    withdraw_account_no  VARCHAR(30)     NOT NULL,
    deposit_bank_code    VARCHAR(10)     NOT NULL,
    deposit_account_no   VARCHAR(30)     NOT NULL,
    deposit_holder_name  VARCHAR(50)     NOT NULL,
    amount               NUMERIC(15, 2)  NOT NULL,
    memo                 VARCHAR(200),
    status               VARCHAR(20)     NOT NULL,
    bank_transaction_no  VARCHAR(30),
    result_code          VARCHAR(20)     NOT NULL,
    result_message       VARCHAR(100)    NOT NULL,
    processed_at         TIMESTAMPTZ     NOT NULL,
    created_at           TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_bank_transfer_no UNIQUE (transfer_no),
    CONSTRAINT uk_bank_transfer_idem_key UNIQUE (idempotency_key),
    CONSTRAINT ck_bank_transfer_amount CHECK (amount > 0),
    CONSTRAINT ck_bank_transfer_status CHECK (status IN ('DONE', 'FAILED'))
);

CREATE TABLE bank_sim_mode (
    id          SMALLINT     PRIMARY KEY,
    mode        VARCHAR(20)  NOT NULL,
    delay_ms    INTEGER      NOT NULL,
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_bank_sim_mode_singleton CHECK (id = 1),
    CONSTRAINT ck_bank_sim_mode_value CHECK (mode IN ('NORMAL', 'DELAY', 'NO_RESPONSE')),
    CONSTRAINT ck_bank_sim_mode_delay CHECK (delay_ms >= 0 AND delay_ms <= 30000)
);

INSERT INTO bank_sim_mode (id, mode, delay_ms, updated_at)
VALUES (1, 'NORMAL', 0, NOW());
