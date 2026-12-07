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
  return OTHER_PEOPLE.find((p) => p.id === id) ?? null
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
    const add = (date: dayjs.Dayjs, [merchantName, totalAmount]: [string, number], type: 'APPROVAL' | 'CANCEL' = 'APPROVAL', approvalNo?: string) => {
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
  const { writerId, approverId: _approverId, ...rest } = claim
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
