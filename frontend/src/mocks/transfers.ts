import dayjs from 'dayjs'
import type {
  ReconItem,
  ReconResult,
  Transfer,
  TransferDetail,
  TransferEvent,
  TransferHistory,
  TransferPreview,
  TransferStatus,
} from '../api/types'
import { cardBillRecon, closingState } from './closing'
import { simModes } from './sim'

// 가짜 카드 대금 이체와 은행, 은행 이체 대사.
// 이체 2인 승인(DEC-45): 등록하면 PENDING(은행 호출 없음), 등록자가 아닌 재무 담당자가 승인하면
// REQUESTED로 바꾼 뒤 은행을 부른다(기획서 5.4).
//  - 은행 정상: 곧 응답 → DONE
//  - 은행 지연·무응답: 응답 제한 3초를 넘기면 실패가 아니라 PROCESSING (은행은 이미 처리했을 수 있음)
//  - PROCESSING은 같은 이체번호로 주기적으로 재조회. 5회 안에 확정 못 하면 MANUAL_CHECK
// 실제 재조회 주기는 30초지만, 가짜에서는 시연하기 좋게 6초로 줄였다.
// 재조회 때 은행이 아직 무응답 모드면 조회도 시간 초과로 본다(시연용 단순화).

const RESPONSE_MS = 1_200
const TIMEOUT_MS = 3_000
const INQUIRY_INTERVAL_MS = 6_000
const MAX_INQUIRY = 5

export const CARD_COMPANIES = [
  { code: 'C01', name: '모의카드사 A', bankCode: '999', accountNo: '110-200-300001', holder: '모의카드사A' },
  { code: 'C02', name: '모의카드사 B', bankCode: '999', accountNo: '110-200-300002', holder: '모의카드사B' },
]

interface Runtime {
  history: TransferHistory[]
  /** 다음에 처리할 일과 시각 */
  next: { kind: 'response' | 'inquiry'; at: number } | null
  /** 요청할 때의 은행 모드 */
  requestMode: string
}

export const transfers: Transfer[] = []
const runtimes = new Map<string, Runtime>()
let seq = 0

const iso = (ms: number) => dayjs(ms).format('YYYY-MM-DDTHH:mm:ss.SSSZ')

function push(no: string, event: TransferEvent, from: TransferStatus | null, to: TransferStatus, at: number, extra: Partial<TransferHistory> = {}) {
  runtimes.get(no)!.history.push({
    eventType: event,
    fromStatus: from,
    toStatus: to,
    inquirySeq: null,
    httpStatus: null,
    bankResultCode: null,
    detailMessage: null,
    occurredAt: iso(at),
    ...extra,
  })
}

function newTransferNo(at: number) {
  seq += 1
  return `PT${dayjs(at).format('YYYYMMDD')}${String(seq).padStart(6, '0')}`
}

function createTransfer(
  company: (typeof CARD_COMPANIES)[number],
  billingMonth: string,
  amount: number,
  at: number,
  createdBy: string,
): Transfer {
  const no = newTransferNo(at)
  const t: Transfer = {
    transferNo: no,
    cardCompanyCode: company.code,
    cardCompanyName: company.name,
    billingMonth,
    amount,
    depositBankCode: company.bankCode,
    depositAccountNo: company.accountNo,
    status: 'PENDING',
    inquiryCount: 0,
    lastInquiryAt: null,
    nextInquiryAt: null,
    requestedAt: null,
    completedAt: null,
    bankResultCode: null,
    bankResultMessage: null,
    createdBy,
    approvedBy: null,
    approvedAt: null,
  }
  transfers.push(t)
  runtimes.set(no, { history: [], next: null, requestMode: 'NORMAL' })
  push(no, 'CREATE', null, 'PENDING', at)
  return t
}

/** 승인: PENDING → REQUESTED, 승인 커밋 뒤 은행 호출(여기서는 응답 시각을 예약) */
function requestBank(t: Transfer, at: number, approvedBy: string) {
  t.status = 'REQUESTED'
  t.approvedBy = approvedBy
  t.approvedAt = iso(at)
  t.requestedAt = iso(at)
  push(t.transferNo, 'REQUEST', 'PENDING', 'REQUESTED', at)
  const rt = runtimes.get(t.transferNo)!
  const mode = simModes.bank.mode
  rt.requestMode = mode === 'NORMAL' || mode === 'BANK_RECORD_DIFF' ? 'NORMAL' : mode
  rt.next = { kind: 'response', at: at + (rt.requestMode === 'NORMAL' ? RESPONSE_MS : TIMEOUT_MS) }
}

/** 로그인 사용자 기준 approvable을 붙여 돌려준다 */
function view(t: Transfer, loginId: string): Transfer {
  return { ...t, approvable: t.status === 'PENDING' && t.createdBy !== loginId }
}

function complete(t: Transfer, at: number) {
  t.status = 'DONE'
  t.completedAt = iso(at)
  t.bankResultCode = '0000'
  t.bankResultMessage = '정상 처리'
  t.nextInquiryAt = null
}

/** 시간이 지난 만큼 은행 응답·시간 초과·재조회를 진행시킨다 */
export function advanceTransfers() {
  const now = Date.now()
  for (const t of transfers) {
    const rt = runtimes.get(t.transferNo)
    if (!rt) continue
    while (rt.next && rt.next.at <= now) {
      const at = rt.next.at
      if (rt.next.kind === 'response') {
        if (rt.requestMode === 'NORMAL') {
          push(t.transferNo, 'RESPONSE', 'REQUESTED', 'DONE', at, { httpStatus: 200, bankResultCode: '0000' })
          complete(t, at)
          rt.next = null
        } else {
          // 은행은 처리했지만 응답이 늦거나 오지 않음 → 실패가 아니라 처리 중
          push(t.transferNo, 'TIMEOUT', 'REQUESTED', 'PROCESSING', at, {
            detailMessage: `Read timed out after ${TIMEOUT_MS}ms`,
          })
          t.status = 'PROCESSING'
          rt.next = { kind: 'inquiry', at: at + INQUIRY_INTERVAL_MS }
          t.nextInquiryAt = iso(rt.next.at)
        }
      } else {
        const n = t.inquiryCount + 1
        t.inquiryCount = n
        t.lastInquiryAt = iso(at)
        if (simModes.bank.mode === 'NO_RESPONSE') {
          push(t.transferNo, 'INQUIRY', 'PROCESSING', 'PROCESSING', at, {
            inquirySeq: n,
            detailMessage: `Read timed out after ${TIMEOUT_MS}ms`,
          })
          if (n >= MAX_INQUIRY) {
            push(t.transferNo, 'MANUAL_CHECK', 'PROCESSING', 'MANUAL_CHECK', at + 10, {
              detailMessage: `재조회 ${MAX_INQUIRY}회 동안 확정되지 않음`,
            })
            t.status = 'MANUAL_CHECK'
            t.nextInquiryAt = null
            rt.next = null
          } else {
            rt.next = { kind: 'inquiry', at: at + INQUIRY_INTERVAL_MS }
            t.nextInquiryAt = iso(rt.next.at)
          }
        } else {
          push(t.transferNo, 'INQUIRY', 'PROCESSING', 'DONE', at, { inquirySeq: n, httpStatus: 200, bankResultCode: '0000' })
          complete(t, at)
          rt.next = null
        }
      }
    }
  }
}

// ── 시드: 두 달 전 청구분은 지난달 8일에 이체 완료 ──
function seedDoneTransfers() {
  const billingMonth = dayjs().subtract(2, 'month').format('YYYY-MM')
  const at = dayjs().subtract(1, 'month').date(8).hour(10).minute(0).second(0).valueOf()
  const amounts = [4_380_000, 1_012_500]
  CARD_COMPANIES.forEach((c, i) => {
    const t = createTransfer(c, billingMonth, amounts[i], at, 'lee.finance')
    requestBank(t, at + 60_000, 'park.finance')
    runtimes.get(t.transferNo)!.next = null
    push(t.transferNo, 'RESPONSE', 'REQUESTED', 'DONE', at + 1500, { httpStatus: 200, bankResultCode: '0000' })
    complete(t, at + 1500)
  })
}
seedDoneTransfers()

// ── 미리보기·실행·조회 ──────────────────────────────

/** 마감 확정 때 받은 카드사 청구 총액(DEC-22). 확정 전이면 null */
function billedAmounts(month: string): Map<string, number> | null {
  if (closingState(month).status !== 'CONFIRMED') return null
  const recon = cardBillRecon(month)
  if (!recon) return null
  return new Map(
    recon.items.filter((i) => i.level === 'SUMMARY').map((i) => [i.cardCompanyCode ?? '', i.actualAmount ?? 0]),
  )
}

export function transferPreview(month: string): TransferPreview | null {
  const billed = billedAmounts(month)
  if (!billed) return null
  const items = CARD_COMPANIES.filter((c) => (billed.get(c.code) ?? 0) > 0).map((c) => {
    const existing = transfers.find((t) => t.billingMonth === month && t.cardCompanyCode === c.code)
    return {
      cardCompanyCode: c.code,
      cardCompanyName: c.name,
      amount: billed.get(c.code) ?? 0,
      depositBankCode: c.bankCode,
      depositAccountNo: c.accountNo,
      depositHolderName: c.holder,
      transferNo: existing?.transferNo ?? null,
      transferStatus: existing?.status ?? null,
    }
  })
  return { billingMonth: month, totalAmount: items.reduce((s, i) => s + i.amount, 0), items }
}

export type ExecuteResult =
  | { ok: true; transfers: Transfer[] }
  | { ok: false; status: number; code: string; message: string }

/** API-PAY-001 이체 등록. PENDING으로 만들고 은행에는 보내지 않는다(DEC-45) */
export function executeTransfers(month: string, loginId: string): ExecuteResult {
  const billed = billedAmounts(month)
  if (!billed) return { ok: false, status: 409, code: 'CLOSING_NOT_CONFIRMED', message: '마감이 확정된 월만 이체할 수 있습니다.' }
  if (transfers.some((t) => t.billingMonth === month)) {
    return { ok: false, status: 409, code: 'TRANSFER_ALREADY_EXISTS', message: '해당 월의 카드 대금 이체가 이미 있습니다.' }
  }
  const now = Date.now()
  // 청구 총액이 0원 이하인 카드사는 이체를 만들지 않는다(DEC-34)
  const created = CARD_COMPANIES.filter((c) => (billed.get(c.code) ?? 0) > 0).map((c) =>
    createTransfer(c, month, billed.get(c.code) ?? 0, now, loginId),
  )
  return { ok: true, transfers: created.map((t) => view(t, loginId)) }
}

/** API-PAY-006 이체 승인. 검사 순서: 404 → 403(등록자) → 409(PENDING 아님) */
export function approveTransfer(no: string, loginId: string): InquiryResult {
  advanceTransfers()
  const t = transfers.find((x) => x.transferNo === no)
  if (!t) return { ok: false, status: 404, code: 'TRANSFER_NOT_FOUND', message: '이체를 찾을 수 없습니다.' }
  if (t.createdBy === loginId) {
    return {
      ok: false,
      status: 403,
      code: 'SELF_TRANSFER_APPROVAL_NOT_ALLOWED',
      message: '본인이 등록한 이체는 승인할 수 없습니다. 다른 재무 담당자가 승인해야 합니다.',
    }
  }
  if (t.status !== 'PENDING') {
    return { ok: false, status: 409, code: 'TRANSFER_NOT_APPROVABLE', message: '승인 대기 중인 이체만 승인할 수 있습니다.' }
  }
  requestBank(t, Date.now(), loginId)
  return { ok: true, transfer: view(t, loginId) }
}

export function transferList(month: string, loginId: string) {
  advanceTransfers()
  const items = transfers.filter((t) => t.billingMonth === month).map((t) => view(t, loginId))
  return {
    items,
    processingCount: items.filter((t) => t.status === 'REQUESTED' || t.status === 'PROCESSING').length,
  }
}

export function transferDetail(no: string, loginId: string): TransferDetail | null {
  advanceTransfers()
  const t = transfers.find((x) => x.transferNo === no)
  if (!t) return null
  return { ...view(t, loginId), history: [...runtimes.get(no)!.history] }
}

export type InquiryResult =
  | { ok: true; transfer: Transfer }
  | { ok: false; status: number; code: string; message: string }

/** [다시 조회]. 은행이 무응답이면 502이고 상태는 그대로 */
export function manualInquiry(no: string, loginId: string): InquiryResult {
  advanceTransfers()
  const t = transfers.find((x) => x.transferNo === no)
  if (!t) return { ok: false, status: 404, code: 'TRANSFER_NOT_FOUND', message: '이체를 찾을 수 없습니다.' }
  if (t.status !== 'PROCESSING' && t.status !== 'MANUAL_CHECK') {
    return {
      ok: false,
      status: 409,
      code: 'TRANSFER_NOT_INQUIRABLE',
      message: '처리 중이거나 수동 확인이 필요한 이체만 다시 조회할 수 있습니다.',
    }
  }
  const now = Date.now()
  if (simModes.bank.mode === 'NO_RESPONSE') {
    push(no, 'MANUAL_INQUIRY', t.status, t.status, now, { detailMessage: `Read timed out after ${TIMEOUT_MS}ms` })
    return { ok: false, status: 502, code: 'EXTERNAL_CALL_FAILED', message: '외부 기관과 통신하지 못했습니다. 잠시 후 다시 시도해 주세요.' }
  }
  push(no, 'MANUAL_INQUIRY', t.status, 'DONE', now, { httpStatus: 200, bankResultCode: '0000' })
  complete(t, now)
  runtimes.get(no)!.next = null
  return { ok: true, transfer: view(t, loginId) }
}

// ── 은행 이체 대사 ──────────────────────────────────

/** 기본 이체 대사 날짜: 가장 최근 이체일 */
export function latestTransferDate(): string | null {
  const dates = transfers.map((t) => t.requestedAt?.slice(0, 10)).filter(Boolean) as string[]
  return dates.sort().at(-1) ?? null
}

const bankRecons = new Map<string, ReconResult[]>()

export function runBankRecon(date: string): ReconResult {
  advanceTransfers()
  const ours = transfers.filter((t) => t.requestedAt?.slice(0, 10) === date)
  const bank = simModes.bank
  const items: ReconItem[] = ours.map((t, i) => {
    const diffTarget = bank.mode === 'BANK_RECORD_DIFF' && (bank.transferNo ? bank.transferNo === t.transferNo : i === 0)
    // 우리 FAILED면 은행이 처리하지 않아 은행 내역에 없음 → 일치, 은행 쪽 값은 null(DEC-35)
    const failed = t.status === 'FAILED'
    const actualAmount = failed ? null : diffTarget ? t.amount + 1 : t.amount
    // 우리 기록이 처리 중·수동 확인이어도 은행은 이미 처리했다(무응답 모드의 뜻)
    const actualStatus: TransferStatus | null = failed ? null : 'DONE'
    const amountOk = failed || actualAmount === t.amount
    const statusOk = failed || actualStatus === t.status
    return {
      level: 'DETAIL',
      cardCompanyCode: t.cardCompanyCode,
      cardCompanyName: t.cardCompanyName,
      approvalNo: null,
      transactionType: null,
      transferNo: t.transferNo,
      expectedAmount: t.amount,
      actualAmount,
      differenceAmount: actualAmount === null ? null : actualAmount - t.amount,
      expectedCount: null,
      actualCount: null,
      expectedStatus: t.status,
      actualStatus,
      matched: amountOk && statusOk,
      mismatchReason: !amountOk ? 'AMOUNT_DIFF' : !statusOk ? 'STATUS_DIFF' : null,
    }
  })
  const list = bankRecons.get(date) ?? []
  // 이체도 은행 내역도 없는 날은 저장하지 않고 runNo 0(DEC-35). 그날 조회는 404
  const empty = items.length === 0
  const result: ReconResult = {
    reconType: 'BANK_TRANSFER',
    baseKey: date,
    runNo: empty ? 0 : list.length + 1,
    reconciledAt: dayjs().format('YYYY-MM-DDTHH:mm:ssZ'),
    matchCount: items.filter((i) => i.matched).length,
    mismatchCount: items.filter((i) => !i.matched).length,
    items,
  }
  if (empty) return result
  list.push(result)
  bankRecons.set(date, list)
  return result
}

export function bankRecon(date: string, runNo?: number): ReconResult | null {
  const list = bankRecons.get(date) ?? []
  return (runNo ? list.find((r) => r.runNo === runNo) : list.at(-1)) ?? null
}

export function bankReconMismatchTotal() {
  return [...bankRecons.values()].reduce((s, list) => s + (list.at(-1)?.mismatchCount ?? 0), 0)
}
