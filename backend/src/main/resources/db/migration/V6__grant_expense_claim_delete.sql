-- CLM-004 (DELETE /api/claims/{claimId})에서 상신 이력이 없는 DRAFT 결의를 물리 삭제하기 위한 앱 계정 권한 추가
GRANT DELETE ON expense_claim TO CCS_APP;
