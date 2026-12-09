// API 명세서 v0.0.7 기준 요청·응답 타입.
// 필드 이름은 명세서와 똑같이 둔다. 명세서가 바뀌면 이 파일부터 고친다.

// ── 공통 ──────────────────────────────────────────────

export type Role = 'EMPLOYEE' | 'APPROVER' | 'FINANCE' | 'ADMIN'

/** 목록 응답. page는 1부터. */
export interface Page<T> {
  page: number
  size: number
  totalCount: number
  items: T[]
}

export interface FieldError {
  /** 요청 JSON 경로. 예: items[0].purpose, allocations[1].rate (배열 0부터) */
  field: string
  message: string
}

/** 모든 API 오류 응답 형식(팀 합의 11/27). fieldErrors는 400에서만. */
export interface ErrorResponse {
  code: string
  message: string
  fieldErrors?: FieldError[] | null
  traceId?: string
}

/** 날짜 "2026-12-01" */
export type IsoDate = string
/** 월 "2026-12" */
export type YearMonth = string
/** 일시 ISO-8601 +09:00 */
export type IsoDateTime = string

// ── 코드값 (테이블 정의서 '코드값' 시트) ──────────────────

export type ClaimStatus = 'DRAFT' | 'SUBMITTED' | 'APPROVED' | 'REJECTED'
export type ApprovalAction = 'SUBMIT' | 'APPROVE' | 'REJECT'
export type TransactionType = 'APPROVAL' | 'CANCEL'
export type EntryType = 'NORMAL' | 'REVERSAL'
export type ClosingStatus = 'OPEN' | 'CLOSING' | 'CONFIRMED' | 'MISMATCH'
export type TransferStatus =
  | 'PENDING'
  | 'REQUESTED'
  | 'PROCESSING'
  | 'DONE'
  | 'FAILED'
  | 'MANUAL_CHECK'
export type TransferEvent =
  | 'CREATE'
  | 'REQUEST'
  | 'RESPONSE'
  | 'TIMEOUT'
  | 'INQUIRY'
  | 'RESEND'
  | 'MANUAL_INQUIRY'
  | 'MANUAL_CHECK'
export type ReconType = 'CARD_BILL' | 'BANK_TRANSFER'
export type ReconLevel = 'SUMMARY' | 'DETAIL'
export type MismatchReason =
  | 'AMOUNT_DIFF'
  | 'COUNT_DIFF'
  | 'STATUS_DIFF'
  | 'ONLY_OURS'
  | 'ONLY_EXTERNAL'
export type OutboxStatus = 'PENDING' | 'SENT' | 'RETRY_WAIT'

// ── 로그인 (API-AUTH-001) ─────────────────────────────

export interface LoginRequest {
  loginId: string
  password: string
}

export interface LoginUser {
  id: number
  name: string
  departmentCode: string
  departmentName: string
  position: string
  /** 메뉴용. APPROVER는 부서장이면 서버가 계산해 넣음 */
  roles: Role[]
}

export interface LoginResponse {
  accessToken: string
  /** 초 단위(7200) */
  expiresIn: number
  user: LoginUser
}

// ── 기준 정보 (API-COM-001·002) ───────────────────────

export interface AccountCode {
  accountCode: string
  accountName: string
  accountType: 'ASSET' | 'LIABILITY' | 'EXPENSE'
}

export interface Department {
  departmentCode: string
  departmentName: string
  parentDepartmentCode: string | null
}

// ── 카드 사용 내역 (API-CARD-001) ─────────────────────

export interface CardTransaction {
  cardTransactionId: number
  cardNoLast4: string
  transactionType: TransactionType
  approvalNo: string
  transactedAt: IsoDateTime
  merchantName: string
  totalAmount: number
  supplyAmount: number
  vatAmount: number
  /** 취소된 승인이면 true. 결의에 담을 수 없음 */
  canceled: boolean
  /** 카드 소속 부서. 배부 기본값(100%) */
  departmentCode: string
  departmentName: string
  claimId: number | null
  claimStatus: ClaimStatus | null
}

// ── 지출결의 (API-CLM-001~007) ────────────────────────

export interface ClaimItemInput {
  cardTransactionId: number
  accountCode?: string
  purpose?: string
}

export interface AllocationInput {
  departmentCode: string
  /** 정수 %, 합계 100 */
  rate: number
}

/** 결의 생성(POST)·수정(PUT) 요청 본문 */
export interface ClaimRequest {
  items: ClaimItemInput[]
  allocations?: AllocationInput[]
}

export interface PersonRef {
  id: number
  name: string
}

export interface ClaimItem {
  claimItemId: number
  cardTransactionId: number
  transactedAt: IsoDateTime
  merchantName: string
  totalAmount: number
  accountCode: string | null
  accountName: string | null
  purpose: string | null
}

export interface ClaimAllocation {
  departmentCode: string
  departmentName: string
  rate: number
}

export interface ApprovalHistory {
  actionType: ApprovalAction
  actorName: string
  reason: string | null
  actedAt: IsoDateTime
}

/** 결의 상세(생성·수정·상신 응답도 같은 형식) */
export interface ClaimDetail {
  claimId: number
  claimStatus: ClaimStatus
  writer: PersonRef
  approver: PersonRef | null
  totalAmount: number
  items: ClaimItem[]
  allocations: ClaimAllocation[]
  /** 전표 상세 링크는 FINANCE만 */
  journalEntryId: number | null
  /** 직원 화면은 번호만 표시 */
  entryNo: string | null
  /** 화면 안내용. DELETE에서 서버가 다시 검사 */
  deletable: boolean
  lastRejectReason: string | null
  history: ApprovalHistory[]
  updatedAt: IsoDateTime
}

export interface ClaimSummary {
  claimId: number
  claimStatus: ClaimStatus
  totalAmount: number
  itemCount: number
  approverName: string | null
  journalEntryId: number | null
  entryNo: string | null
  deletable: boolean
  lastRejectReason: string | null
  updatedAt: IsoDateTime
}

export interface ApproverPreview {
  /** 없으면 null → 상신 때 409 APPROVER_NOT_FOUND */
  approver: { id: number; name: string; position: string } | null
}

// ── 결재 (API-APV-001~003) ────────────────────────────

export type ApprovalBox = 'PENDING' | 'DONE'

export interface ApprovalItem {
  claimId: number
  writerName: string
  writerDepartmentName: string
  totalAmount: number
  itemCount: number
  claimStatus: ClaimStatus
  /** 첫 항목 가맹점명 외 n건 · 첫 항목 용도 */
  summary: string
  submittedAt: IsoDateTime
  decidedAt: IsoDateTime | null
  /** 화면 안내용. 승인 때 서버가 다시 검사 */
  approvable: boolean
}

export interface RejectRequest {
  /** 1~500자 */
  reason: string
}

export interface DecisionResponse {
  claimId: number
  claimStatus: 'APPROVED' | 'REJECTED'
  journalEntryId: number | null
  entryNo: string | null
  decidedAt: IsoDateTime
}

// ── 전표 (API-LED-001·002) ────────────────────────────

export interface JournalEntrySummary {
  journalEntryId: number
  entryNo: string
  entryType: EntryType
  entryDate: IsoDate
  accountingMonth: YearMonth
  claimId: number
  debitTotal: number
  creditTotal: number
  balanced: boolean
  originalEntryId: number | null
  reversalEntryIds: number[]
}

export interface JournalLine {
  lineNo: number
  accountCode: string
  accountName: string
  /** D 차변, C 대변 */
  debitCredit: 'D' | 'C'
  amount: number
  departmentCode: string
  /** 카드 거래로 만든 전표는 모든 줄에 있음(v0.0.9, DEC-30) */
  cardCompanyCode: string | null
  /** cardCompanyCode가 있으면 함께 옴(v0.0.9) */
  cardCompanyName: string | null
  cardTransactionId: number | null
}

export interface JournalEntryDetail extends JournalEntrySummary {
  reversalCardTransactionId: number | null
  lines: JournalLine[]
}

// ── 월 마감 (API-CLS-001~003) ─────────────────────────

export interface ClosingRun {
  closingRunId: number
  runNo: number
  targetCount: number
  processedCount: number
  allocatedTotalAmount: number
  startedAt: IsoDateTime
  finishedAt: IsoDateTime | null
}

export interface ClosingState {
  closingMonth: YearMonth
  status: ClosingStatus
  latestRun: ClosingRun | null
  cardBillRecon: { matchCount: number; mismatchCount: number } | null
  runs: {
    runNo: number
    status: ClosingStatus
    startedAt: IsoDateTime
    finishedAt: IsoDateTime | null
  }[]
}

export interface AllocationResultItem {
  journalEntryId: number
  entryNo: string
  departmentCode: string
  /** 음수면 반대 분개 */
  baseAmount: number
  rate: number
  allocatedAmount: number
  /** 끝전을 더한 부서 */
  remainder: boolean
}

export interface AllocationResult extends Page<AllocationResultItem> {
  summary: {
    departmentCode: string
    departmentName: string
    allocatedAmount: number
    entryCount: number
  }[]
  totalAllocatedAmount: number
}

// ── 대사 (API-RCN-001~003) ────────────────────────────

export interface ReconItem {
  level: ReconLevel
  cardCompanyCode: string | null
  cardCompanyName: string | null
  approvalNo: string | null
  transactionType: TransactionType | null
  transferNo: string | null
  expectedAmount: number | null
  actualAmount: number | null
  /** 외부 − 우리 */
  differenceAmount: number | null
  expectedCount: number | null
  actualCount: number | null
  expectedStatus: TransferStatus | null
  actualStatus: TransferStatus | null
  matched: boolean
  mismatchReason: MismatchReason | null
}

export interface ReconResult {
  reconType: ReconType
  /** 2026-11 또는 2026-12-08 */
  baseKey: string
  runNo: number
  reconciledAt: IsoDateTime
  matchCount: number
  mismatchCount: number
  items: ReconItem[]
}

// ── 카드 대금 이체 (API-PAY-001~006) ──────────────────

export interface Transfer {
  transferNo: string
  cardCompanyCode: string
  cardCompanyName: string
  billingMonth: YearMonth
  amount: number
  depositBankCode: string
  depositAccountNo: string
  status: TransferStatus
  /** 재조회 횟수(최대 5) */
  inquiryCount: number
  lastInquiryAt: IsoDateTime | null
  nextInquiryAt: IsoDateTime | null
  requestedAt: IsoDateTime | null
  completedAt: IsoDateTime | null
  bankResultCode: string | null
  bankResultMessage: string | null
  // ↓ 이체 2인 승인(v0.0.12, DEC-45, 백엔드 V9). V9 전 서버는 보내지 않으므로 선택 필드로 둔다
  /** 이체를 등록한 재무 담당자 loginId */
  createdBy?: string
  /** 승인한 재무 담당자 loginId. PENDING이면 null */
  approvedBy?: string | null
  approvedAt?: IsoDateTime | null
  /** 로그인 사용자가 지금 승인할 수 있는지(PENDING이고 등록자가 아님). 없거나 false면 승인 버튼을 숨긴다 */
  approvable?: boolean
}

export interface TransferHistory {
  eventType: TransferEvent
  fromStatus: TransferStatus | null
  toStatus: TransferStatus
  inquirySeq: number | null
  httpStatus: number | null
  bankResultCode: string | null
  detailMessage: string | null
  occurredAt: IsoDateTime
}

export interface TransferDetail extends Transfer {
  history: TransferHistory[]
}

export interface TransferList {
  items: Transfer[]
  /** REQUESTED+PROCESSING 수. 0이면 폴링 멈춤 */
  processingCount: number
}

export interface TransferExecuteResponse {
  billingMonth: YearMonth
  transfers: Transfer[]
}

export interface TransferPreview {
  billingMonth: YearMonth
  totalAmount: number
  items: {
    cardCompanyCode: string
    cardCompanyName: string
    amount: number
    depositBankCode: string
    depositAccountNo: string
    depositHolderName: string
    /** 이미 이체를 만들었으면 그 번호 */
    transferNo: string | null
    transferStatus: TransferStatus | null
  }[]
}

// ── 홈 (API-HOME-001) ─────────────────────────────────

export interface HomeSummary {
  monthlyUsageAmount: number
  unclaimedCount: number
  /** APPROVER만. 결재 배지 */
  pendingApprovalCount: number | null
  /** FINANCE만. Clock 기준 지난달 */
  closingMonth: YearMonth | null
  closingStatus: ClosingStatus | null
  processingTransferCount: number | null
  reconMismatchCount: number | null
}

// ── 관리 (API-ADM-001~005) ────────────────────────────

export interface MemberAdminItem {
  memberId: number
  loginId: string
  name: string
  departmentCode: string
  position: string
  roles: Role[]
  /** 부서장 여부 */
  manager: boolean
  // ↓ 로그인 실패 잠금(v0.0.12, DEC-47, 백엔드 V8). V8 전 서버는 보내지 않는다
  /** 로그인 5회 실패로 잠김. 해제는 API-ADM-004 */
  locked?: boolean
  /** 연속 로그인 실패 횟수(0~5) */
  loginFailCount?: number
}

/** API-ADM-004 잠금 해제 응답 */
export interface UnlockResponse {
  memberId: number
  locked: boolean
  loginFailCount: number
}

export type MemberAuditEvent = 'ROLE_CHANGE' | 'MANAGER_CHANGE' | 'ACCOUNT_LOCK' | 'ACCOUNT_UNLOCK'

/** API-ADM-005 사용자 감사 이력 한 줄 */
export interface MemberAuditHistory {
  auditHistoryId: number
  eventType: MemberAuditEvent
  /** MANAGER_CHANGE는 새 부서장 */
  targetMemberId: number
  targetLoginId: string
  targetName: string
  /** MANAGER_CHANGE만 */
  departmentCode: string | null
  /** ROLE_CHANGE: 권한 코드 쉼표. MANAGER_CHANGE: 이전 부서장 memberId. 잠금·해제: UNLOCKED/LOCKED */
  beforeValue: string | null
  afterValue: string | null
  /** 변경한 관리자 loginId. 로그인 실패 잠금은 SYSTEM */
  actorLoginId: string
  occurredAt: IsoDateTime
}

// ── 부서 예산 (API-BUD-001·002, 선택) ─────────────────

export interface BudgetItem {
  departmentCode: string
  departmentName: string
  /** 처음 배정액(바뀌지 않음) */
  budgetAmount: number
  /** 승인 차감 − 반대 분개 복원(DEC-46). 예산 조회 응답에 아직 없음(V10 merge 뒤 박서준이 추가 예정) */
  usedAmount?: number
  balanceAmount: number
}

export interface BudgetTransferRequest {
  month: YearMonth
  fromDepartmentCode: string
  toDepartmentCode: string
  amount: number
}

export interface BudgetTransferResponse {
  budgetTransferId: number
  /** 이동 후 보내는 부서 잔액 */
  fromBalanceAmount: number
  /** 이동 후 받는 부서 잔액 */
  toBalanceAmount: number
}

// ── ERP 전송 현황 (API-ERP-001, 선택) ──────────────────

export interface ErpOutboxItem {
  entryNo: string
  sendStatus: OutboxStatus
  retryCount: number
  sentAt: IsoDateTime | null
  lastErrorMessage: string | null
  /** 전표 상세(API-LED-002)로 이동 */
  journalEntryId: number
  /** RETRY_WAIT일 때 다음 전송 시각 */
  nextRetryAt: IsoDateTime | null
}
