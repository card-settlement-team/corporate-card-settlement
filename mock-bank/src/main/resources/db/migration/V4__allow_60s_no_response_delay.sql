ALTER TABLE bank_sim_mode
    DROP CONSTRAINT ck_bank_sim_mode_delay;

ALTER TABLE bank_sim_mode
    ADD CONSTRAINT ck_bank_sim_mode_delay CHECK (delay_ms >= 0 AND delay_ms <= 65000);
