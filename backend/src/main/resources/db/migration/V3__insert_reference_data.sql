-- 기준 정보 초기 데이터 (테이블 정의서 '코드값' ACCOUNT_CODE, '공유 기준 데이터' 카드사)
-- 앱 계정은 두 테이블에 SELECT만 있으므로 스키마 계정이 넣음

INSERT INTO account_code (account_code, account_name, account_type, created_by, updated_by) VALUES ('811', '복리후생비', 'EXPENSE', 'SYSTEM', 'SYSTEM');
INSERT INTO account_code (account_code, account_name, account_type, created_by, updated_by) VALUES ('812', '여비교통비', 'EXPENSE', 'SYSTEM', 'SYSTEM');
INSERT INTO account_code (account_code, account_name, account_type, created_by, updated_by) VALUES ('813', '기업업무추진비', 'EXPENSE', 'SYSTEM', 'SYSTEM');
INSERT INTO account_code (account_code, account_name, account_type, created_by, updated_by) VALUES ('814', '통신비', 'EXPENSE', 'SYSTEM', 'SYSTEM');
INSERT INTO account_code (account_code, account_name, account_type, created_by, updated_by) VALUES ('822', '차량유지비', 'EXPENSE', 'SYSTEM', 'SYSTEM');
INSERT INTO account_code (account_code, account_name, account_type, created_by, updated_by) VALUES ('830', '소모품비', 'EXPENSE', 'SYSTEM', 'SYSTEM');
INSERT INTO account_code (account_code, account_name, account_type, created_by, updated_by) VALUES ('135', '부가세대급금', 'ASSET', 'SYSTEM', 'SYSTEM');
INSERT INTO account_code (account_code, account_name, account_type, created_by, updated_by) VALUES ('253', '미지급금', 'LIABILITY', 'SYSTEM', 'SYSTEM');

INSERT INTO card_company (card_company_code, card_company_name, settlement_bank_code, settlement_account_no, settlement_holder_name, created_by, updated_by)
VALUES ('C01', '모의카드사 A', '999', '110-200-300001', '모의카드사A', 'SYSTEM', 'SYSTEM');
INSERT INTO card_company (card_company_code, card_company_name, settlement_bank_code, settlement_account_no, settlement_holder_name, created_by, updated_by)
VALUES ('C02', '모의카드사 B', '999', '110-200-300002', '모의카드사B', 'SYSTEM', 'SYSTEM');
