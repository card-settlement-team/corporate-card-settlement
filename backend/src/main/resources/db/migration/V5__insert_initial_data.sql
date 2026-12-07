-- 초기 기준 데이터 (테이블 정의서 v0.0.9 '공유 기준 데이터' 시트 기준)
-- 실행 계정: CCS_OWNER (Flyway)
-- 적재 순서: department(manager_member_id NULL) -> member -> member_role -> department.manager_member_id UPDATE -> corporate_card
-- 참고: card_company(C01, C02)는 V3__insert_reference_data.sql에 이미 존재하므로 제외

-- 1. 부서 (5개)
INSERT INTO department (department_code, department_name, parent_department_code, manager_member_id, use_yn, created_by, updated_by)
VALUES ('D100', '경영지원본부', NULL, NULL, 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO department (department_code, department_name, parent_department_code, manager_member_id, use_yn, created_by, updated_by)
VALUES ('D110', '영업1팀', 'D100', NULL, 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO department (department_code, department_name, parent_department_code, manager_member_id, use_yn, created_by, updated_by)
VALUES ('D120', '영업2팀', 'D100', NULL, 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO department (department_code, department_name, parent_department_code, manager_member_id, use_yn, created_by, updated_by)
VALUES ('D130', '개발팀', 'D100', NULL, 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO department (department_code, department_name, parent_department_code, manager_member_id, use_yn, created_by, updated_by)
VALUES ('D140', '재무팀', 'D100', NULL, 'Y', 'SYSTEM', 'SYSTEM');

-- 2. 사용자 (20명, 초기 비밀번호 평문: password1234 -> BCrypt 해시)
-- D100 경영지원본부
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'admin', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '시스템관리자', 'D100', '본부장', 'Y', 'SYSTEM', 'SYSTEM');

-- D140 재무팀
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'finance.lee', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '이재무', 'D140', '팀장', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'finance.park', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '박재무', 'D140', '대리', 'Y', 'SYSTEM', 'SYSTEM');

-- D110 영업1팀
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'kim.manager', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '김팀장', 'D110', '팀장', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'kim.employee', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '김직원', 'D110', '사원', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'lee.employee', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '이영업', 'D110', '대리', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'park.employee', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '박영업', 'D110', '과장', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'choi.employee', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '최영업', 'D110', '사원', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'jung.employee', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '정영업', 'D110', '주임', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'retired.user', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '퇴사자', 'D110', '사원', 'N', 'SYSTEM', 'SYSTEM');

-- D120 영업2팀
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'kang.manager', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '강팀장', 'D120', '팀장', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'han.employee', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '한영업', 'D120', '대리', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'yoon.employee', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '윤영업', 'D120', '사원', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'jang.employee', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '장영업', 'D120', '과장', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'lim.employee', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '임영업', 'D120', '사원', 'Y', 'SYSTEM', 'SYSTEM');

-- D130 개발팀
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'seo.manager', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '서팀장', 'D130', '팀장', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'oh.employee', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '오개발', 'D130', '선임', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'shin.employee', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '신개발', 'D130', '책임', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'kwon.employee', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '권개발', 'D130', '사원', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, position_name, use_yn, created_by, updated_by)
VALUES (seq_member.NEXTVAL, 'hwang.employee', '$2a$10$gJzPHOeJMDPqenXN0e4kjOhaC.2MzYg3LtM1FY6iy6aJcyW4BMvCK', '황개발', 'D130', '대리', 'Y', 'SYSTEM', 'SYSTEM');

-- 3. 사용자 권한 (member_role: EMPLOYEE, FINANCE, ADMIN만 저장. APPROVER는 부서장 여부로 서버 계산)
INSERT INTO member_role (member_id, role_code, created_by)
SELECT member_id, 'ADMIN', 'SYSTEM' FROM member WHERE login_id = 'admin';
INSERT INTO member_role (member_id, role_code, created_by)
SELECT member_id, 'EMPLOYEE', 'SYSTEM' FROM member WHERE login_id = 'admin';

INSERT INTO member_role (member_id, role_code, created_by)
SELECT member_id, 'FINANCE', 'SYSTEM' FROM member WHERE login_id IN ('finance.lee', 'finance.park');
INSERT INTO member_role (member_id, role_code, created_by)
SELECT member_id, 'EMPLOYEE', 'SYSTEM' FROM member WHERE login_id IN ('finance.lee', 'finance.park');

INSERT INTO member_role (member_id, role_code, created_by)
SELECT member_id, 'EMPLOYEE', 'SYSTEM'
FROM member
WHERE login_id NOT IN ('admin', 'finance.lee', 'finance.park');

-- 4. 부서장 지정 (department.manager_member_id UPDATE)
UPDATE department SET manager_member_id = (SELECT member_id FROM member WHERE login_id = 'admin') WHERE department_code = 'D100';
UPDATE department SET manager_member_id = (SELECT member_id FROM member WHERE login_id = 'kim.manager') WHERE department_code = 'D110';
UPDATE department SET manager_member_id = (SELECT member_id FROM member WHERE login_id = 'kang.manager') WHERE department_code = 'D120';
UPDATE department SET manager_member_id = (SELECT member_id FROM member WHERE login_id = 'seo.manager') WHERE department_code = 'D130';
UPDATE department SET manager_member_id = (SELECT member_id FROM member WHERE login_id = 'finance.lee') WHERE department_code = 'D140';

-- 5. 법인카드 (10장: 공유 기준 데이터 C01-0000000001~0007, C02-0000000001~0003)
INSERT INTO corporate_card (card_id, card_company_code, card_ref_no, card_no_last4, holder_member_id, department_code, use_yn, created_by, updated_by)
VALUES (seq_corporate_card.NEXTVAL, 'C01', 'C01-0000000001', '1001', (SELECT member_id FROM member WHERE login_id = 'kim.manager'), 'D110', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO corporate_card (card_id, card_company_code, card_ref_no, card_no_last4, holder_member_id, department_code, use_yn, created_by, updated_by)
VALUES (seq_corporate_card.NEXTVAL, 'C01', 'C01-0000000002', '1002', (SELECT member_id FROM member WHERE login_id = 'lee.employee'), 'D110', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO corporate_card (card_id, card_company_code, card_ref_no, card_no_last4, holder_member_id, department_code, use_yn, created_by, updated_by)
VALUES (seq_corporate_card.NEXTVAL, 'C01', 'C01-0000000003', '1003', (SELECT member_id FROM member WHERE login_id = 'park.employee'), 'D110', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO corporate_card (card_id, card_company_code, card_ref_no, card_no_last4, holder_member_id, department_code, use_yn, created_by, updated_by)
VALUES (seq_corporate_card.NEXTVAL, 'C01', 'C01-0000000004', '1004', (SELECT member_id FROM member WHERE login_id = 'kang.manager'), 'D120', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO corporate_card (card_id, card_company_code, card_ref_no, card_no_last4, holder_member_id, department_code, use_yn, created_by, updated_by)
VALUES (seq_corporate_card.NEXTVAL, 'C01', 'C01-0000000005', '1005', (SELECT member_id FROM member WHERE login_id = 'han.employee'), 'D120', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO corporate_card (card_id, card_company_code, card_ref_no, card_no_last4, holder_member_id, department_code, use_yn, created_by, updated_by)
VALUES (seq_corporate_card.NEXTVAL, 'C01', 'C01-0000000006', '1006', (SELECT member_id FROM member WHERE login_id = 'seo.manager'), 'D130', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO corporate_card (card_id, card_company_code, card_ref_no, card_no_last4, holder_member_id, department_code, use_yn, created_by, updated_by)
VALUES (seq_corporate_card.NEXTVAL, 'C01', 'C01-0000000007', '1007', (SELECT member_id FROM member WHERE login_id = 'kim.employee'), 'D110', 'Y', 'SYSTEM', 'SYSTEM');

INSERT INTO corporate_card (card_id, card_company_code, card_ref_no, card_no_last4, holder_member_id, department_code, use_yn, created_by, updated_by)
VALUES (seq_corporate_card.NEXTVAL, 'C02', 'C02-0000000001', '2001', (SELECT member_id FROM member WHERE login_id = 'finance.lee'), 'D140', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO corporate_card (card_id, card_company_code, card_ref_no, card_no_last4, holder_member_id, department_code, use_yn, created_by, updated_by)
VALUES (seq_corporate_card.NEXTVAL, 'C02', 'C02-0000000002', '2002', (SELECT member_id FROM member WHERE login_id = 'oh.employee'), 'D130', 'Y', 'SYSTEM', 'SYSTEM');
INSERT INTO corporate_card (card_id, card_company_code, card_ref_no, card_no_last4, holder_member_id, department_code, use_yn, created_by, updated_by)
VALUES (seq_corporate_card.NEXTVAL, 'C02', 'C02-0000000003', '2003', (SELECT member_id FROM member WHERE login_id = 'yoon.employee'), 'D120', 'Y', 'SYSTEM', 'SYSTEM');
