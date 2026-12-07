import dayjs from 'dayjs'
import type {
  AccountCode,
  ApprovalHistory,
  CardTransaction,
  ClaimAllocation,
  ClaimDetail,
  Department,
  ErrorResponse,
} from '../api/types'
import { MOCK_USERS, type MockUser } from './data'

// 가짜 API가 쓰는 메모리 DB. 새로고침하면 처음으로 돌아간다.
// 값은 API 명세서 예시와 테이블 정의서 '코드값'·'공유 기준 데이터'를 흉내 낸 것.

export const ACCOUNT_CODES: AccountCode[] = [
  { accountCode: '811', accountName: '복리후생비', accountType: 'EXPENSE' },
  { accountCode: '812', accountName: '여비교통비', accountType: 'EXPENSE' },
  { accountCode: '813', accountName: '기업업무추진비', accountType: 'EXPENSE' },
  { accountCode: '814', accountName: '통신비', accountType: 'EXPENSE' },
  { accountCode: '822', accountName: '차량유지비', accountType: 'EXPENSE' },
  { accountCode: '830', accountName: '소모품비', accountType: 'EXPENSE' },
  { accountCode: '135', accountName: '부가세대급금', accountType: 'ASSET' },
  { accountCode: '253', accountName: '미지급금', accountType: 'LIABILITY' },
]

interface MockDepartment extends Department {
  managerId: number | null
}

export const DEPARTMENTS: MockDepartment[] = [
  { departmentCode: 'D100', departmentName: '영업본부', parentDepartmentCode: null, managerId: 30 },
  { departmentCode: 'D110', departmentName: '영업1팀', parentDepartmentCode: 'D100', managerId: 3 },
  { departmentCode: 'D120', departmentName: '영업2팀', parentDepartmentCode: 'D100', managerId: 31 },
  { departmentCode: 'D300', departmentName: '재무팀', parentDepartmentCode: null, managerId: 32 },
  // 부서장이 없는 부서: 예상 결재자 null → 상신 409 APPROVER_NOT_FOUND 확인용
  { departmentCode: 'D900', departmentName: '경영지원팀', parentDepartmentCode: null, managerId: null },
]

/** 로그인 계정 외에 결재자로만 나오는 사람 */
const OTHER_PEOPLE = [
  { id: 30, name: '정본부장', position: '본부장' },
  { id: 31, name: '오팀장', position: '팀장' },
  { id: 32, name: '한재무팀장', position: '팀장' },
]

export function personById(id: number) {
  const user = MOCK_USERS.find((u) => u.id === id)
  if (user) return { id: user.id, name: user.name, position: user.position }
  const other = OTHER_PEOPLE.find((p) => p.id === id)
  if (other) return other
  const m = ADMIN_MEMBERS.find((x) => x.memberId === id)
  return m ? { id: m.memberId, name: m.name, position: m.position } : null
}

// ── 사용자·조직도 (관리 화면) ─────────────────────
// 로그인 가능한 가짜 계정 4명 + 결재자·부서원으로만 나오는 사람들.
// 권한은 EMPLOYEE·FINANCE·ADMIN만 저장하고, APPROVER는 부서장이면 계산한다(DEC-20).

export interface AdminMember {
  memberId: number
  loginId: string
  name: string
  departmentCode: string
  position: string
  storedRoles: ('EMPLOYEE' | 'FINANCE' | 'ADMIN')[]
}

export const ADMIN_MEMBERS: AdminMember[] = [
  ...MOCK_USERS.map((u) => ({
    memberId: u.id,
    loginId: u.loginId,
    name: u.name,
    departmentCode: u.departmentCode,
    position: u.position,
    storedRoles: u.roles.filter((r) => r !== 'APPROVER') as AdminMember['storedRoles'],
  })),
  { memberId: 30, loginId: 'jung.head', name: '정본부장', departmentCode: 'D100', position: '본부장', storedRoles: ['EMPLOYEE'] },
  { memberId: 31, loginId: 'oh.lead', name: '오팀장', departmentCode: 'D120', position: '팀장', storedRoles: ['EMPLOYEE'] },
  { memberId: 32, loginId: 'han.finlead', name: '한재무팀장', departmentCode: 'D300', position: '팀장', storedRoles: ['EMPLOYEE', 'FINANCE'] },
  { memberId: 13, loginId: 'jung.staff', name: '정사원', departmentCode: 'D110', position: '사원', storedRoles: ['EMPLOYEE'] },
  { memberId: 14, loginId: 'han.daeri', name: '한대리', departmentCode: 'D120', position: '대리', storedRoles: ['EMPLOYEE'] },
  { memberId: 21, loginId: 'seo.fin', name: '서주임', departmentCode: 'D300', position: '주임', storedRoles: ['EMPLOYEE', 'FINANCE'] },
  { memberId: 22, loginId: 'yoon.staff', name: '윤사원', departmentCode: 'D900', position: '사원', storedRoles: ['EMPLOYEE'] },
]

export function isManager(memberId: number) {
  return DEPARTMENTS.some((d) => d.managerId === memberId)
}

export function memberRoles(m: AdminMember) {
  return [...m.storedRoles, ...(isManager(m.memberId) ? (['APPROVER'] as const) : [])]
}

export function departmentName(code: string) {
  return DEPARTMENTS.find((d) => d.departmentCode === code)?.departmentName ?? code
}

/** 작성자 부서장. 작성자가 부서장이면 상위 부서장(기획서 10장). 작성자 본인은 나오지 않음. */
export function approverFor(user: MockUser) {
  let dept = DEPARTMENTS.find((d) => d.departmentCode === user.departmentCode)
  while (dept) {
    if (dept.managerId && dept.managerId !== user.id) return personById(dept.managerId)
    dept = DEPARTMENTS.find((d) => d.departmentCode === dept!.parentDepartmentCode)
  }
  return null
}

// ── 카드 내역 ─────────────────────────────────────

interface MockCardTransaction extends Omit<CardTransaction, 'claimId' | 'claimStatus' | 'canceled'> {
  ownerId: number
}

const MERCHANTS: [string, number][] = [
  ['한식당 다온', 33000],
  ['카페 온더코너', 12500],
  ['KTX 코레일', 59800],
  ['오피스디포 강남점', 27500],
  ['GS칼텍스 역삼주유소', 70000],
  ['일식당 스미레', 88000],
  ['택시(카카오T)', 15400],
  ['문구센터', 9900],
]

let nextCardTxId = 300

function buildCardTransactions(): MockCardTransaction[] {
  const rows: MockCardTransaction[] = []
  const today = dayjs()
  const thisMonth = today.startOf('month')
  const lastMonth = thisMonth.subtract(1, 'month')

  for (const user of MOCK_USERS) {
    const last4 = String(1000 + user.id).slice(-4)
    const add = (at: dayjs.Dayjs, [merchantName, totalAmount]: [string, number], type: 'APPROVAL' | 'CANCEL' = 'APPROVAL', approvalNo?: string) => {
      // 오늘 날짜에 시각이 지금보다 뒤면 지금보다 조금 앞으로 당긴다(아직 안 쓴 카드 내역이 보이지 않게)
      const date = at.isAfter(dayjs()) ? dayjs().subtract(10 + rows.length, 'minute') : at
      const vatAmount = Math.floor(totalAmount / 11)
      const id = ++nextCardTxId
      rows.push({
        cardTransactionId: id,
        ownerId: user.id,
        cardNoLast4: last4,
        transactionType: type,
        approvalNo: approvalNo ?? String(30012000 + id),
        transactedAt: date.format('YYYY-MM-DDTHH:mm:ssZ'),
        merchantName,
        totalAmount,
        supplyAmount: totalAmount - vatAmount,
        vatAmount,
        departmentCode: user.departmentCode,
        departmentName: user.departmentName,
      })
      return rows[rows.length - 1]
    }

    // 지난달 2건
    add(lastMonth.add(17, 'day').hour(12).minute(20), MERCHANTS[5])
    add(lastMonth.add(24, 'day').hour(9).minute(5), MERCHANTS[2])
    // 이번 달: 오늘까지 날짜에 골고루
    const days = Math.max(1, today.date())
    MERCHANTS.slice(0, 5).forEach((m, i) => {
      const day = Math.min(days, 1 + i * 2)
      add(thisMonth.add(day - 1, 'day').hour(11 + i).minute(10 + i * 7), m)
    })
    // 이번 달에 취소된 승인 1건 (결의에 담을 수 없음)
    const canceled = add(thisMonth.add(Math.min(days, 3) - 1, 'day').hour(19).minute(40), MERCHANTS[6])
    add(dayjs(canceled.transactedAt).add(30, 'minute'), MERCHANTS[6], 'CANCEL', canceled.approvalNo)
  }
  return rows
}

export const cardTransactions = buildCardTransactions()

/** 결의에 담긴 카드 내역: cardTransactionId → claimId */
export const claimedBy = new Map<number, number>()

export function isCanceled(tx: MockCardTransaction) {
  return (
    tx.transactionType === 'APPROVAL' &&
    cardTransactions.some((t) => t.transactionType === 'CANCEL' && t.approvalNo === tx.approvalNo)
  )
}

export function toCardTransaction(tx: MockCardTransaction): CardTransaction {
  const claimId = claimedBy.get(tx.cardTransactionId) ?? null
  const { ownerId: _ownerId, ...rest } = tx
  return {
    ...rest,
    canceled: isCanceled(tx),
    claimId,
    claimStatus: claimId ? (claims.get(claimId)?.claimStatus ?? null) : null,
  }
}

// ── 결의 ──────────────────────────────────────────

export interface MockClaim extends ClaimDetail {
  writerId: number
  approverId: number | null
  submittedAt: string | null
  decidedAt: string | null
}

export const claims = new Map<number, MockClaim>()
let nextClaimId = 14

export function newClaimId() {
  return ++nextClaimId
}

export function now() {
  return dayjs().format('YYYY-MM-DDTHH:mm:ssZ')
}

export function toClaimDetail(claim: MockClaim, requesterId: number): ClaimDetail {
  const { writerId, approverId: _approverId, submittedAt: _s, decidedAt: _d, ...rest } = claim
  const everSubmitted = claim.history.some((h) => h.actionType === 'SUBMIT')
  return {
    ...rest,
    deletable: writerId === requesterId && claim.claimStatus === 'DRAFT' && !everSubmitted,
  }
}

export function addHistory(claim: MockClaim, entry: ApprovalHistory) {
  claim.history = [...claim.history, entry]
}

export function allocationsWithNames(list: { departmentCode: string; rate: number }[]): ClaimAllocation[] {
  return list.map((a) => ({ ...a, departmentName: departmentName(a.departmentCode) }))
}

// ── 멱등 기록 ─────────────────────────────────────
// 2xx만 저장하고 4xx·5xx는 저장하지 않는다(DEC-15).

interface IdemRecord {
  requestHash: string
  status: number
  body: unknown
}

export const idempotency = new Map<string, IdemRecord>()

export function idemKey(userId: number, path: string, key: string) {
  return `${userId}:${path}:${key}`
}

// ── 오류 ──────────────────────────────────────────

export function errorBody(code: string, message: string, fieldErrors: ErrorResponse['fieldErrors'] = null): ErrorResponse {
  return { code, message, fieldErrors, traceId: crypto.randomUUID().replaceAll('-', '').slice(0, 16) }
}

// ── 결재함 확인용 초기 결의 ───────────────────────
// 새로고침할 때마다 다시 만든다. 박팀장(id 3) 결재함에 대기 3건, 처리 완료 2건.

const KIM = MOCK_USERS.find((u) => u.loginId === 'kim.employee')!

function seedTransaction(when: dayjs.Dayjs, merchantName: string, totalAmount: number, type: 'APPROVAL' | 'CANCEL' = 'APPROVAL', approvalNo?: string) {
  const at = when.isAfter(dayjs()) ? dayjs().subtract(5, 'minute') : when
  const vatAmount = Math.floor(totalAmount / 11)
  const id = ++nextCardTxId
  const tx: MockCardTransaction = {
    cardTransactionId: id,
    ownerId: KIM.id,
    cardNoLast4: String(1000 + KIM.id).slice(-4),
    transactionType: type,
    approvalNo: approvalNo ?? String(30012000 + id),
    transactedAt: at.format('YYYY-MM-DDTHH:mm:ssZ'),
    merchantName,
    totalAmount,
    supplyAmount: totalAmount - vatAmount,
    vatAmount,
    departmentCode: KIM.departmentCode,
    departmentName: KIM.departmentName,
  }
  cardTransactions.push(tx)
  return tx
}

function seedClaim(opts: {
  claimId: number
  items: { tx: MockCardTransaction; accountCode: string; purpose: string }[]
  allocations?: { departmentCode: string; rate: number }[]
  submittedAt: dayjs.Dayjs
  decided?: { status: 'APPROVED' | 'REJECTED'; at: dayjs.Dayjs; reason?: string }
}) {
  const approver = personById(3)!
  const items = opts.items.map(({ tx, accountCode, purpose }, i) => {
    claimedBy.set(tx.cardTransactionId, opts.claimId)
    return {
      claimItemId: opts.claimId * 100 + i,
      cardTransactionId: tx.cardTransactionId,
      transactedAt: tx.transactedAt,
      merchantName: tx.merchantName,
      totalAmount: tx.totalAmount,
      accountCode,
      accountName: ACCOUNT_CODES.find((a) => a.accountCode === accountCode)?.accountName ?? null,
      purpose,
    }
  })
  const submittedAt = opts.submittedAt.format('YYYY-MM-DDTHH:mm:ssZ')
  const history: ApprovalHistory[] = [{ actionType: 'SUBMIT', actorName: KIM.name, reason: null, actedAt: submittedAt }]
  const decidedAt = opts.decided?.at.format('YYYY-MM-DDTHH:mm:ssZ') ?? null
  if (opts.decided) {
    history.push({
      actionType: opts.decided.status === 'APPROVED' ? 'APPROVE' : 'REJECT',
      actorName: approver.name,
      reason: opts.decided.reason ?? null,
      actedAt: decidedAt!,
    })
  }
  const approved = opts.decided?.status === 'APPROVED'
  claims.set(opts.claimId, {
    claimId: opts.claimId,
    claimStatus: opts.decided?.status ?? 'SUBMITTED',
    writerId: KIM.id,
    approverId: approver.id,
    writer: { id: KIM.id, name: KIM.name },
    approver: { id: approver.id, name: approver.name },
    totalAmount: items.reduce((s, i) => s + i.totalAmount, 0),
    items,
    allocations: allocationsWithNames(opts.allocations ?? [{ departmentCode: KIM.departmentCode, rate: 100 }]),
    journalEntryId: approved ? 80 + opts.claimId : null,
    entryNo: approved ? `JE${opts.decided!.at.format('YYYYMMDD')}${String(80 + opts.claimId).padStart(6, '0')}` : null,
    deletable: false,
    lastRejectReason: opts.decided?.status === 'REJECTED' ? (opts.decided.reason ?? null) : null,
    history,
    updatedAt: decidedAt ?? submittedAt,
    submittedAt,
    decidedAt,
  })
}

function seedApprovalBox() {
  const today = dayjs()
  const monthStart = today.startOf('month')
  // 이번 달 안의 날짜로 맞춘다(한 결의 같은 달)
  const daysAgo = (n: number, h: number, m = 0) => {
    const d = today.subtract(n, 'day').hour(h).minute(m)
    return d.isBefore(monthStart) ? monthStart.hour(h).minute(m) : d
  }
  // 이번 달의 토요일 밤(주말·심야 사용 확인 표시용). 없으면 1일 밤.
  let saturday = monthStart.day(6)
  if (saturday.isBefore(monthStart)) saturday = saturday.add(7, 'day')
  const weekendNight = (saturday.isAfter(today) ? monthStart : saturday).hour(22).minute(35)

  const dinner = seedTransaction(weekendNight, '일식당 스미레', 352000)
  seedClaim({
    claimId: 11,
    items: [{ tx: dinner, accountCode: '813', purpose: '고객사 연말 저녁 미팅' }],
    submittedAt: daysAgo(2, 9, 12),
  })

  const taxi = seedTransaction(daysAgo(3, 7, 40), '택시(카카오T)', 18700)
  const ktx = seedTransaction(daysAgo(3, 8, 5), 'KTX 코레일', 59800)
  seedClaim({
    claimId: 12,
    items: [
      { tx: ktx, accountCode: '812', purpose: '부산 고객사 출장' },
      { tx: taxi, accountCode: '812', purpose: '부산 고객사 출장' },
    ],
    allocations: [
      { departmentCode: 'D110', rate: 70 },
      { departmentCode: 'D120', rate: 30 },
    ],
    submittedAt: daysAgo(1, 17, 30),
  })

  // 상신 뒤에 카드사가 취소를 보내온 내역 → 승인하면 409 CLAIM_HAS_CANCELED_TRANSACTION
  const flower = seedTransaction(daysAgo(1, 13, 20), '플라워룸 꽃집', 55000)
  seedClaim({
    claimId: 13,
    items: [{ tx: flower, accountCode: '811', purpose: '팀원 결혼 축하 화환' }],
    submittedAt: daysAgo(0, 9, 0),
  })
  seedTransaction(daysAgo(0, 10, 15), '플라워룸 꽃집', 55000, 'CANCEL', flower.approvalNo)

  const lunch = seedTransaction(daysAgo(5, 12, 10), '한식당 다온', 66000)
  seedClaim({
    claimId: 10,
    items: [{ tx: lunch, accountCode: '811', purpose: '팀 점심 회의' }],
    submittedAt: daysAgo(5, 14, 0),
    decided: { status: 'APPROVED', at: daysAgo(4, 10, 30) },
  })

  const supplies = seedTransaction(daysAgo(6, 15, 45), '오피스디포 강남점', 41800)
  seedClaim({
    claimId: 9,
    items: [{ tx: supplies, accountCode: '830', purpose: '구매' }],
    submittedAt: daysAgo(6, 16, 0),
    decided: { status: 'REJECTED', at: daysAgo(5, 9, 20), reason: '용도를 구체적으로 적어 주세요. 어떤 물품인지 함께 적어 주세요.' },
  })
}

seedApprovalBox()

// ── 모의 카드사 (제어판 IF-SIM-002~004, 즉시 수신 API-CARD-002) ──
// 제어판에서 만든 거래는 먼저 카드사 쪽에만 생기고, '즉시 수신'(또는 5분 주기)으로 우리 쪽에 들어온다.

export const SIM_CARDS = MOCK_USERS.map((u) => {
  const company = u.roles.includes('FINANCE') ? 'C02' : 'C01'
  return {
    cardRefNo: `${company}-${String(u.id).padStart(10, '0')}`,
    cardCompanyCode: company,
    cardNoLast4: String(1000 + u.id).slice(-4),
    holderName: u.name,
    ownerId: u.id,
  }
})

interface OutboxTx extends MockCardTransaction {
  cardRefNo: string
  cardCompanyCode: string
  registeredAt: string
}

/** 카드사에만 있고 아직 우리가 받지 않은 거래 */
const cardCompanyOutbox: OutboxTx[] = []

function toSimItem(tx: MockCardTransaction, extra?: { cardRefNo?: string; cardCompanyCode?: string; registeredAt?: string }) {
  const card = SIM_CARDS.find((c) => c.ownerId === tx.ownerId)
  return {
    cardCompanyCode: extra?.cardCompanyCode ?? card?.cardCompanyCode ?? 'C01',
    approvalNo: tx.approvalNo,
    transactionType: tx.transactionType,
    cardRefNo: extra?.cardRefNo ?? card?.cardRefNo ?? '',
    cardNoLast4: tx.cardNoLast4,
    transactedAt: tx.transactedAt,
    totalAmount: tx.totalAmount,
    supplyAmount: tx.supplyAmount,
    vatAmount: tx.vatAmount,
    merchantName: tx.merchantName,
    merchantBusinessNo: null,
    registeredAt: extra?.registeredAt ?? tx.transactedAt,
  }
}

export type SimTxResult = { ok: true; item: ReturnType<typeof toSimItem> } | { ok: false; status: number; code: string; message: string }

export function createSimTransaction(body: {
  cardRefNo?: string
  transactionType?: 'APPROVAL' | 'CANCEL'
  approvalNo?: string
  totalAmount?: number
  vatAmount?: number
  merchantName?: string
  transactedAt?: string
}): SimTxResult {
  const card = SIM_CARDS.find((c) => c.cardRefNo === body.cardRefNo)
  if (!card) return { ok: false, status: 404, code: 'CARD_NOT_FOUND', message: '카드를 찾을 수 없습니다.' }
  const owner = MOCK_USERS.find((u) => u.id === card.ownerId)!
  const all = [...cardTransactions, ...cardCompanyOutbox]
  let base: { totalAmount: number; vatAmount: number; merchantName: string; approvalNo: string }
  if (body.transactionType === 'CANCEL') {
    const original = all.find((t) => t.approvalNo === body.approvalNo && t.transactionType === 'APPROVAL' && t.ownerId === card.ownerId)
    if (!original) return { ok: false, status: 400, code: 'INVALID_REQUEST', message: '취소할 원 승인 내역이 없습니다.' }
    if (all.some((t) => t.approvalNo === original.approvalNo && t.transactionType === 'CANCEL')) {
      return { ok: false, status: 400, code: 'INVALID_REQUEST', message: '이미 취소된 승인입니다.' }
    }
    base = { totalAmount: original.totalAmount, vatAmount: original.vatAmount, merchantName: original.merchantName, approvalNo: original.approvalNo }
  } else {
    if (!body.totalAmount || body.totalAmount <= 0) {
      return { ok: false, status: 400, code: 'INVALID_REQUEST', message: '승인 금액을 입력해 주세요.' }
    }
    const vat = body.vatAmount ?? Math.floor(body.totalAmount / 11)
    base = { totalAmount: body.totalAmount, vatAmount: vat, merchantName: body.merchantName || '시연 가맹점', approvalNo: '' }
  }
  const id = ++nextCardTxId
  const nowAt = dayjs()
  const tx: OutboxTx = {
    cardTransactionId: id,
    ownerId: card.ownerId,
    cardNoLast4: card.cardNoLast4,
    transactionType: body.transactionType ?? 'APPROVAL',
    approvalNo: base.approvalNo || String(30012000 + id),
    transactedAt: (body.transactedAt ? dayjs(body.transactedAt) : nowAt).format('YYYY-MM-DDTHH:mm:ssZ'),
    merchantName: base.merchantName,
    totalAmount: base.totalAmount,
    supplyAmount: base.totalAmount - base.vatAmount,
    vatAmount: base.vatAmount,
    departmentCode: owner.departmentCode,
    departmentName: owner.departmentName,
    cardRefNo: card.cardRefNo,
    cardCompanyCode: card.cardCompanyCode,
    registeredAt: nowAt.format('YYYY-MM-DDTHH:mm:ssZ'),
  }
  cardCompanyOutbox.push(tx)
  return { ok: true, item: toSimItem(tx, tx) }
}

/** 최근 승인 중 취소되지 않은 것(카드사 기준: 받은 것 + 아직 안 받은 것) */
export function recentApprovals(cardRefNo: string | null, limit: number) {
  const all = [...cardTransactions, ...cardCompanyOutbox]
  const owners = cardRefNo ? SIM_CARDS.filter((c) => c.cardRefNo === cardRefNo).map((c) => c.ownerId) : null
  return all
    .filter((t) => t.transactionType === 'APPROVAL')
    .filter((t) => !owners || owners.includes(t.ownerId))
    .filter((t) => !all.some((c) => c.transactionType === 'CANCEL' && c.approvalNo === t.approvalNo))
    .sort((a, b) => b.transactedAt.localeCompare(a.transactedAt))
    .slice(0, limit)
    .map((t) => toSimItem(t, 'cardRefNo' in t ? (t as OutboxTx) : undefined))
}

/**
 * 즉시 수신. 카드사가 보낸 내역을 (카드사, 승인번호, 구분) 기준으로 한 번만 저장한다.
 * duplicate면 카드사가 같은 내역을 두 번 넣어 보낸다(모의 모드 DUPLICATE).
 */
export function collectFromCardCompany(duplicate: boolean) {
  const from = dayjs().subtract(5, 'minute')
  const sent = duplicate ? [...cardCompanyOutbox, ...cardCompanyOutbox] : [...cardCompanyOutbox]
  let saved = 0
  for (const tx of sent) {
    const exists = cardTransactions.some((t) => t.approvalNo === tx.approvalNo && t.transactionType === tx.transactionType)
    if (exists) continue
    const { cardRefNo: _r, cardCompanyCode: _c, registeredAt: _g, ...row } = tx
    cardTransactions.push(row)
    saved++
  }
  cardCompanyOutbox.length = 0
  return {
    requestedFrom: from.format('YYYY-MM-DDTHH:mm:ssZ'),
    requestedTo: dayjs().format('YYYY-MM-DDTHH:mm:ssZ'),
    receivedCount: sent.length,
    savedCount: saved,
    duplicateCount: sent.length - saved,
  }
}
