-- 테이블 정의서 v0.0.9 '공유 기준 데이터' 및 메인 백엔드 V5__insert_initial_data.sql 기준 법인카드 10장 소지자명 동기화
UPDATE mock_card SET holder_name = '김팀장' WHERE card_ref_no = 'C01-0000000001';
UPDATE mock_card SET holder_name = '이영업' WHERE card_ref_no = 'C01-0000000002';
UPDATE mock_card SET holder_name = '박영업' WHERE card_ref_no = 'C01-0000000003';
UPDATE mock_card SET holder_name = '강팀장' WHERE card_ref_no = 'C01-0000000004';
UPDATE mock_card SET holder_name = '한영업' WHERE card_ref_no = 'C01-0000000005';
UPDATE mock_card SET holder_name = '서팀장' WHERE card_ref_no = 'C01-0000000006';
UPDATE mock_card SET holder_name = '김직원' WHERE card_ref_no = 'C01-0000000007';
UPDATE mock_card SET holder_name = '이재무' WHERE card_ref_no = 'C02-0000000001';
UPDATE mock_card SET holder_name = '오개발' WHERE card_ref_no = 'C02-0000000002';
UPDATE mock_card SET holder_name = '윤영업' WHERE card_ref_no = 'C02-0000000003';
