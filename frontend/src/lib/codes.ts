import type {
  ApprovalAction,
  ClaimStatus,
  ClosingStatus,
  EntryType,
  MemberAuditEvent,
  MismatchReason,
  OutboxStatus,
  Role,
  TransactionType,
  TransferEvent,
  TransferStatus,
} from '../api/types'

// 상태는 색과 글자로 함께 보여 준다(기획서 6장 화면 원칙).
// 서버는 영문 코드만 보내고 한글 표시는 프론트가 한다(팀 합의 11/27).

/** antd Tag color 값 */
export type TagColor =
  | 'default'
  | 'processing'
  | 'success'
  | 'warning'
  | 'error'
  | 'volcano'
  | 'purple'
  | 'blue'

export interface CodeInfo {
  label: string
  color: TagColor
}

export const ROLE_LABEL: Record<Role, string> = {
  EMPLOYEE: '직원',
  APPROVER: '결재자',
  FINANCE: '재무',
  ADMIN: '관리자',
}

/** 사용자 감사 이력 구분(코드값 MEMBER_AUDIT_EVENT, DEC-47) */
export const MEMBER_AUDIT_EVENT: Record<MemberAuditEvent, CodeInfo> = {
  ROLE_CHANGE: { label: '권한 변경', color: 'blue' },
  MANAGER_CHANGE: { label: '부서장 지정', color: 'purple' },
  ACCOUNT_LOCK: { label: '계정 잠금', color: 'error' },
  ACCOUNT_UNLOCK: { label: '잠금 해제', color: 'success' },
}

export const CLAIM_STATUS: Record<ClaimStatus, CodeInfo> = {
  DRAFT: { label: '작성 중', color: 'default' },
  SUBMITTED: { label: '결재 중', color: 'processing' },
  APPROVED: { label: '승인', color: 'success' },
  REJECTED: { label: '반려', color: 'error' },
}

export const APPROVAL_ACTION: Record<ApprovalAction, CodeInfo> = {
  SUBMIT: { label: '상신', color: 'processing' },
  APPROVE: { label: '승인', color: 'success' },
  REJECT: { label: '반려', color: 'error' },
}

export const TRANSACTION_TYPE: Record<TransactionType, CodeInfo> = {
  APPROVAL: { label: '승인', color: 'blue' },
  CANCEL: { label: '취소', color: 'volcano' },
}

export const ENTRY_TYPE: Record<EntryType, CodeInfo> = {
  NORMAL: { label: '일반', color: 'default' },
  REVERSAL: { label: '반대 분개', color: 'purple' },
}

export const CLOSING_STATUS: Record<ClosingStatus, CodeInfo> = {
  OPEN: { label: '열림', color: 'default' },
  CLOSING: { label: '마감 중', color: 'processing' },
  CONFIRMED: { label: '확정', color: 'success' },
  MISMATCH: { label: '불일치', color: 'error' },
}

export const TRANSFER_STATUS: Record<TransferStatus, CodeInfo> = {
  PENDING: { label: '승인 대기', color: 'purple' },
  REQUESTED: { label: '요청함', color: 'processing' },
  PROCESSING: { label: '처리 중', color: 'warning' },
  DONE: { label: '완료', color: 'success' },
  FAILED: { label: '실패', color: 'volcano' },
  // 팀 합의 11/27: 빨간 표시, [다시 조회]만 둔다
  MANUAL_CHECK: { label: '수동 확인 필요', color: 'error' },
}

export const TRANSFER_EVENT: Record<TransferEvent, string> = {
  CREATE: '이체 등록',
  REQUEST: '은행 요청',
  RESPONSE: '은행 응답',
  TIMEOUT: '시간 초과·연결 오류',
  INQUIRY: '재조회',
  RESEND: '같은 번호 재전송',
  MANUAL_INQUIRY: '[다시 조회]',
  MANUAL_CHECK: '수동 확인 필요 전환',
}

export const MISMATCH_REASON: Record<MismatchReason, string> = {
  AMOUNT_DIFF: '금액 다름',
  COUNT_DIFF: '건수 다름',
  STATUS_DIFF: '상태 다름',
  ONLY_OURS: '회사 기록에만 있음',
  ONLY_EXTERNAL: '외부 기관 기록에만 있음',
}

export const OUTBOX_STATUS: Record<OutboxStatus, CodeInfo> = {
  PENDING: { label: '대기', color: 'default' },
  SENT: { label: '전송됨', color: 'success' },
  RETRY_WAIT: { label: '재시도 대기', color: 'warning' },
}

/** 카드사 코드 → 이름. 응답에 cardCompanyName이 없을 때(/sim/cards, v0.0.8 이전 전표 응답) 쓴다. */
export const CARD_COMPANY_NAME: Record<string, string> = {
  C01: '모의카드사 A',
  C02: '모의카드사 B',
}

export function cardCompanyName(code: string | null | undefined): string {
  if (!code) return '-'
  return CARD_COMPANY_NAME[code] ?? code
}

/** 은행 코드 → 이름. 이체 응답에는 은행 코드만 온다(모의 은행 999). */
export const BANK_NAME: Record<string, string> = {
  '999': '모의은행',
}

/** 입금 계좌 표시용: "모의은행(999)" */
export function bankLabel(code: string | null | undefined): string {
  if (!code) return '-'
  return BANK_NAME[code] ? `${BANK_NAME[code]}(${code})` : code
}
