CREATE SEQUENCE seq_card_approval_no START WITH 1 INCREMENT BY 1;

ALTER TABLE card_sim_mode
    DROP CONSTRAINT ck_card_sim_mode_value;

ALTER TABLE card_sim_mode
    ADD CONSTRAINT ck_card_sim_mode_value CHECK (mode IN ('NORMAL', 'WRONG_BILL', 'DUPLICATE'));

CREATE INDEX ix_mock_card_tx_registered_at
    ON mock_card_transaction (registered_at, card_company_code, approval_no, transaction_type);

-- 공유 기준 데이터 카드 10장 (소지자명은 메인 백엔드/설계 문서 확정 전까지 NULL 유지)
INSERT INTO mock_card (card_company_code, card_ref_no, card_no_last4, holder_name, use_yn)
VALUES
    ('C01', 'C01-0000000001', '0001', NULL, 'Y'),
    ('C01', 'C01-0000000002', '0002', NULL, 'Y'),
    ('C01', 'C01-0000000003', '0003', NULL, 'Y'),
    ('C01', 'C01-0000000004', '0004', NULL, 'Y'),
    ('C01', 'C01-0000000005', '0005', NULL, 'Y'),
    ('C01', 'C01-0000000006', '0006', NULL, 'Y'),
    ('C01', 'C01-0000000007', '0007', NULL, 'Y'),
    ('C02', 'C02-0000000001', '0001', NULL, 'Y'),
    ('C02', 'C02-0000000002', '0002', NULL, 'Y'),
    ('C02', 'C02-0000000003', '0003', NULL, 'Y')
ON CONFLICT (card_company_code, card_ref_no) DO NOTHING;
