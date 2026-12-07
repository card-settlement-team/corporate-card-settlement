import dayjs from 'dayjs'
import type {
  AllocationResult,
  AllocationResultItem,
  ClosingState,
  ClosingStatus,
  ReconItem,
  ReconResult,
} from '../api/types'
import { departmentName } from './db'
import { simModes } from './sim'

// 가짜 월 마감 엔진. 실제 서버처럼 시간이 지나면서 진행 건수가 올라가고,
// 다 끝나면 카드사 청구 대사를 해서 확정(CONFIRMED) 또는 불일치(MISMATCH)가 된다.
// 전표는 달마다 같은 씨앗으로 만든 가짜 데이터(1,200건 남짓).

const RUN_DURATION_MS = 9_000

export interface SyntheticEntry {
  journalEntryId: number
  entryNo: string
  cardCompanyCode: 'C01' | 'C02'
  approvalNo: string
  /** 음수면 반대 분개 */
  baseAmount: number
  allocations: { departmentCode: string; rate: number }[]
}

/** 같은 달이면 늘 같은 값이 나오는 난수 */
function seeded(seed: number) {
  let t = seed >>> 0
  return () => {
    t += 0x6d2b79f5
    let r = Math.imul(t ^ (t >>> 15), 1 | t)
    r ^= r + Math.imul(r ^ (r >>> 7), 61 | r)
    return ((r ^ (r >>> 14)) >>> 0) / 4294967296
  }
}

const RATE_PATTERNS: { departmentCode: string; rate: number }[][] = [
  [{ departmentCode: 'D110', rate: 100 }],
  [{ departmentCode: 'D120', rate: 100 }],
  [{ departmentCode: 'D300', rate: 100 }],
  [{ departmentCode: 'D900', rate: 100 }],
  [
    { departmentCode: 'D110', rate: 70 },
    { departmentCode: 'D120', rate: 30 },
  ],
  [
    { departmentCode: 'D110', rate: 34 },
    { departmentCode: 'D120', rate: 33 },
    { departmentCode: 'D300', rate: 33 },
  ],
]

const entriesCache = new Map<string, SyntheticEntry[]>()

export function entriesFor(month: string): SyntheticEntry[] {
  const cached = entriesCache.get(month)
  if (cached) return cached
  const rand = seeded(Number(month.replace('-', '')))
  const count = 1150 + Math.floor(rand() * 120)
  const ymd = month.replace('-', '')
  const list: SyntheticEntry[] = []
  for (let i = 0; i < count; i++) {
    const id = Number(`${ymd.slice(2)}${String(i + 1).padStart(4, '0')}`)
    const reversal = rand() < 0.02
    const amount = (Math.floor(rand() * 2900) + 30) * 100 + (rand() < 0.3 ? Math.floor(rand() * 99) + 1 : 0)
    list.push({
      journalEntryId: id,
      entryNo: `JE${ymd}${String(id).padStart(6, '0').slice(-6)}`,
      cardCompanyCode: rand() < 0.72 ? 'C01' : 'C02',
      approvalNo: String(30010000 + i),
      baseAmount: reversal ? -amount : amount,
      allocations: RATE_PATTERNS[Math.floor(rand() * RATE_PATTERNS.length)],
    })
  }
  entriesCache.set(month, list)
  return list
}

/** 원 미만 절사, 남는 끝전은 비율이 가장 큰 부서에(기획서 5.2) */
function allocate(entry: SyntheticEntry): AllocationResultItem[] {
  const parts = entry.allocations.map((a) => ({
    departmentCode: a.departmentCode,
    rate: a.rate,
    amount: Math.trunc((entry.baseAmount * a.rate) / 100),
  }))
  const remainder = entry.baseAmount - parts.reduce((s, p) => s + p.amount, 0)
  const maxIdx = parts.reduce((best, p, i) => (p.rate > parts[best].rate ? i : best), 0)
  parts[maxIdx].amount += remainder
  return parts.map((p, i) => ({
    journalEntryId: entry.journalEntryId,
    entryNo: entry.entryNo,
    departmentCode: p.departmentCode,
    baseAmount: entry.baseAmount,
    rate: p.rate,
    allocatedAmount: p.amount,
    remainder: remainder !== 0 && i === maxIdx,
  }))
}

// ── 마감 실행 상태 ────────────────────────────────

interface MockRun {
  closingRunId: number
  runNo: number
  startedAt: number
  finishedAt: number | null
  status: ClosingStatus
  /** 이 실행이 끝날 때의 청구 대사 결과 */
  recon: ReconResult | null
  /** 실행을 시작할 때의 모의 카드사 모드(청구액 틀리게 등) */
  cardMode: { mode: string; cardCompanyCode?: string; diffAmount?: number }
}

const runsByMonth = new Map<string, MockRun[]>()
let nextRunId = 6

function targetMonth() {
  return dayjs().subtract(1, 'month').format('YYYY-MM')
}

/** 지난달보다 이전 달은 이미 확정된 것으로 둔다 */
function ensureHistory(month: string) {
  if (runsByMonth.has(month)) return
  if (month < targetMonth()) {
    const started = dayjs(`${month}-01`).add(1, 'month').date(3).hour(9).valueOf()
    const run: MockRun = {
      closingRunId: nextRunId++,
      runNo: 1,
      startedAt: started,
      finishedAt: started + 95_000,
      status: 'CONFIRMED',
      recon: null,
      cardMode: { mode: 'NORMAL' },
    }
    run.recon = buildCardBillRecon(month, run)
    runsByMonth.set(month, [run])
  } else {
    runsByMonth.set(month, [])
  }
}

function buildCardBillRecon(month: string, run: MockRun): ReconResult {
  const entries = entriesFor(month)
  const items: ReconItem[] = []
  for (const code of ['C01', 'C02'] as const) {
    const own = entries.filter((e) => e.cardCompanyCode === code)
    const expectedAmount = own.reduce((s, e) => s + e.baseAmount, 0)
    const wrong = run.cardMode.mode === 'WRONG_BILL' && (run.cardMode.cardCompanyCode ?? 'C01') === code
    const diff = wrong ? (run.cardMode.diffAmount ?? 1000) : 0
    const name = code === 'C01' ? '모의카드사 A' : '모의카드사 B'
    items.push({
      level: 'SUMMARY',
      cardCompanyCode: code,
      cardCompanyName: name,
      approvalNo: null,
      transactionType: null,
      transferNo: null,
      expectedAmount,
      actualAmount: expectedAmount + diff,
      differenceAmount: diff,
      expectedCount: own.length,
      actualCount: own.length,
      expectedStatus: null,
      actualStatus: null,
      matched: diff === 0,
      mismatchReason: diff === 0 ? null : 'AMOUNT_DIFF',
    })
    if (wrong) {
      // 2단계: 불일치한 카드사만 건별로 비교해 원인 거래를 찾는다(DEC-04)
      const target = own.find((e) => e.baseAmount > 0)!
      items.push({
        level: 'DETAIL',
        cardCompanyCode: code,
        cardCompanyName: name,
        approvalNo: target.approvalNo,
        transactionType: 'APPROVAL',
        transferNo: null,
        expectedAmount: target.baseAmount,
        actualAmount: target.baseAmount + diff,
        differenceAmount: diff,
        expectedCount: null,
        actualCount: null,
        expectedStatus: null,
        actualStatus: null,
        matched: false,
        mismatchReason: 'AMOUNT_DIFF',
      })
    }
  }
  const summary = items.filter((i) => i.level === 'SUMMARY')
  return {
    reconType: 'CARD_BILL',
    baseKey: month,
    runNo: run.runNo,
    reconciledAt: dayjs(run.finishedAt ?? Date.now()).format('YYYY-MM-DDTHH:mm:ssZ'),
    matchCount: summary.filter((i) => i.matched).length,
    mismatchCount: summary.filter((i) => !i.matched).length,
    items,
  }
}

/** 시간이 지난 만큼 진행시키고, 다 됐으면 대사해서 끝낸다 */
function advance(month: string, run: MockRun) {
  if (run.status !== 'CLOSING') return
  if (Date.now() - run.startedAt >= RUN_DURATION_MS) {
    run.finishedAt = run.startedAt + RUN_DURATION_MS
    run.recon = buildCardBillRecon(month, run)
    run.status = run.recon.mismatchCount === 0 ? 'CONFIRMED' : 'MISMATCH'
  }
}

function iso(ms: number | null) {
  return ms === null ? null : dayjs(ms).format('YYYY-MM-DDTHH:mm:ssZ')
}

export function closingState(month: string): ClosingState {
  ensureHistory(month)
  const runs = runsByMonth.get(month)!
  const latest = runs.at(-1)
  if (latest) advance(month, latest)
  const entries = entriesFor(month)
  // 끝전까지 배부하므로 배부 합계 = 전표 금액 합계
  const total = entries.reduce((s, e) => s + e.baseAmount, 0)
  const processed = latest
    ? latest.status === 'CLOSING'
      ? Math.min(entries.length, Math.floor(((Date.now() - latest.startedAt) / RUN_DURATION_MS) * entries.length))
      : entries.length
    : 0
  // 500건씩 나눠 처리하므로 진행 건수는 청크 단위로 오른다(기획서 5.3)
  const processedChunked = latest?.status === 'CLOSING' ? Math.floor(processed / 100) * 100 : processed
  const processedAmount = entries.slice(0, processedChunked).reduce((s, e) => s + e.baseAmount, 0)
  return {
    closingMonth: month,
    status: latest?.status ?? 'OPEN',
    latestRun: latest
      ? {
          closingRunId: latest.closingRunId,
          runNo: latest.runNo,
          targetCount: entries.length,
          processedCount: processedChunked,
          allocatedTotalAmount: latest.status === 'CLOSING' ? processedAmount : total,
          startedAt: iso(latest.startedAt)!,
          finishedAt: iso(latest.finishedAt),
        }
      : null,
    cardBillRecon: latest?.recon
      ? { matchCount: latest.recon.matchCount, mismatchCount: latest.recon.mismatchCount }
      : null,
    runs: runs.slice(0, -1).map((r) => ({
      runNo: r.runNo,
      status: r.status,
      startedAt: iso(r.startedAt)!,
      finishedAt: iso(r.finishedAt),
    })),
  }
}

export type StartResult = { ok: true; state: ClosingState } | { ok: false; status: number; code: string; message: string }

export function startClosing(month: string): StartResult {
  if (!/^\d{4}-(0[1-9]|1[0-2])$/.test(month)) {
    return { ok: false, status: 400, code: 'INVALID_REQUEST', message: '입력값을 확인해 주세요.' }
  }
  if (month >= dayjs().format('YYYY-MM')) {
    return { ok: false, status: 400, code: 'INVALID_CLOSING_MONTH', message: '아직 끝나지 않은 월은 마감할 수 없습니다.' }
  }
  const state = closingState(month)
  if (state.status === 'CLOSING') {
    return { ok: false, status: 409, code: 'CLOSING_IN_PROGRESS', message: '해당 월이 마감 중입니다. 마감이 끝난 뒤 다시 시도해 주세요.' }
  }
  if (state.status === 'CONFIRMED') {
    return { ok: false, status: 409, code: 'CLOSING_ALREADY_CONFIRMED', message: '이미 확정된 월입니다.' }
  }
  const runs = runsByMonth.get(month)!
  const card = simModes.card
  runs.push({
    closingRunId: nextRunId++,
    runNo: runs.length + 1,
    startedAt: Date.now(),
    finishedAt: null,
    status: 'CLOSING',
    recon: null,
    cardMode: { mode: card.mode, cardCompanyCode: card.cardCompanyCode, diffAmount: card.diffAmount },
  })
  return { ok: true, state: closingState(month) }
}

export function cardBillRecon(month: string, runNo?: number): ReconResult | null {
  closingState(month)
  const runs = runsByMonth.get(month)!
  const run = runNo ? runs.find((r) => r.runNo === runNo) : [...runs].reverse().find((r) => r.recon)
  return run?.recon ?? null
}

export function allocationResult(month: string, departmentCode: string | null, page: number, size: number): AllocationResult {
  const state = closingState(month)
  const processed = state.latestRun?.processedCount ?? 0
  const rows = entriesFor(month).slice(0, processed).flatMap(allocate)
  const byDept = new Map<string, { allocatedAmount: number; entryCount: number }>()
  for (const r of rows) {
    const cur = byDept.get(r.departmentCode) ?? { allocatedAmount: 0, entryCount: 0 }
    cur.allocatedAmount += r.allocatedAmount
    cur.entryCount += 1
    byDept.set(r.departmentCode, cur)
  }
  const filtered = departmentCode ? rows.filter((r) => r.departmentCode === departmentCode) : rows
  return {
    summary: [...byDept.entries()]
      .map(([code, v]) => ({ departmentCode: code, departmentName: departmentName(code), ...v }))
      .sort((a, b) => a.departmentCode.localeCompare(b.departmentCode)),
    totalAllocatedAmount: rows.reduce((s, r) => s + r.allocatedAmount, 0),
    page,
    size,
    totalCount: filtered.length,
    items: filtered.slice((page - 1) * size, page * size),
  }
}

/** 홈 요약용: 마감 대상월(지난달) 상태와 최근 청구 대사 불일치 수 */
export function homeClosingInfo() {
  const month = targetMonth()
  const state = closingState(month)
  return { closingMonth: month, closingStatus: state.status, mismatch: state.cardBillRecon?.mismatchCount ?? 0 }
}
