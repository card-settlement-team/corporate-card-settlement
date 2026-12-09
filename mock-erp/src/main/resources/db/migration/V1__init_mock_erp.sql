CREATE TABLE erp_journal (
    journal_id        BIGSERIAL     PRIMARY KEY,
    entry_no          VARCHAR(20)   NOT NULL,
    entry_type        VARCHAR(20)   NOT NULL,
    entry_date        DATE          NOT NULL,
    accounting_month  VARCHAR(7)    NOT NULL,
    original_entry_no VARCHAR(20),
    payload           TEXT          NOT NULL,
    request_hash      CHAR(64)      NOT NULL,
    request_count     INTEGER       NOT NULL DEFAULT 1,
    received_at       TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_erp_journal_entry_no UNIQUE (entry_no),
    CONSTRAINT ck_erp_journal_entry_type CHECK (entry_type IN ('NORMAL', 'REVERSAL')),
    CONSTRAINT ck_erp_journal_request_count CHECK (request_count >= 1)
);

CREATE INDEX ix_erp_journal_received_at
    ON erp_journal (received_at DESC, journal_id DESC);

CREATE TABLE erp_sim_mode (
    id          SMALLINT     PRIMARY KEY,
    mode        VARCHAR(20)  NOT NULL,
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_erp_sim_mode_singleton CHECK (id = 1),
    CONSTRAINT ck_erp_sim_mode_value CHECK (mode IN ('NORMAL', 'FAILURE'))
);

INSERT INTO erp_sim_mode (id, mode, updated_at)
VALUES (1, 'NORMAL', NOW());
