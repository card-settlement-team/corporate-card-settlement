-- 테이블 정의서 v0.0.7 '공유 기준 데이터' 카드 뒷 4자리 일치 (C01: 1001~1007, C02: 2001~2003)
UPDATE mock_card SET card_no_last4 = '1001' WHERE card_ref_no = 'C01-0000000001';
UPDATE mock_card SET card_no_last4 = '1002' WHERE card_ref_no = 'C01-0000000002';
UPDATE mock_card SET card_no_last4 = '1003' WHERE card_ref_no = 'C01-0000000003';
UPDATE mock_card SET card_no_last4 = '1004' WHERE card_ref_no = 'C01-0000000004';
UPDATE mock_card SET card_no_last4 = '1005' WHERE card_ref_no = 'C01-0000000005';
UPDATE mock_card SET card_no_last4 = '1006' WHERE card_ref_no = 'C01-0000000006';
UPDATE mock_card SET card_no_last4 = '1007' WHERE card_ref_no = 'C01-0000000007';
UPDATE mock_card SET card_no_last4 = '2001' WHERE card_ref_no = 'C02-0000000001';
UPDATE mock_card SET card_no_last4 = '2002' WHERE card_ref_no = 'C02-0000000002';
UPDATE mock_card SET card_no_last4 = '2003' WHERE card_ref_no = 'C02-0000000003';
