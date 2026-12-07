ALTER TABLE bank_sim_mode
    DROP CONSTRAINT ck_bank_sim_mode_value;

ALTER TABLE bank_sim_mode
    ADD CONSTRAINT ck_bank_sim_mode_value CHECK (mode IN ('NORMAL', 'DELAY', 'NO_RESPONSE', 'BANK_RECORD_DIFF'));

ALTER TABLE bank_sim_mode
    ADD COLUMN diff_amount NUMERIC(15, 0) NOT NULL DEFAULT 0,
    ADD COLUMN target_transfer_no VARCHAR(50);

CREATE INDEX ix_bank_transfer_processed_at
    ON bank_transfer (processed_at, transfer_id);
