import dayjs from 'dayjs'
import type { ErpOutboxItem } from '../api/types'
import { claims } from './db'
import { simModes } from './sim'

// 가짜 ERP 전표 전송(아웃박스, DEC-40·44)과 모의 ERP 수신 기록(IF-SIM-005).
// - 전표를 만드는 트랜잭션(결의 승인, 반대 분개)에서 아웃박스 행을 PENDING으로 넣는다.
// - 전송 작업은 10초마다 PENDING과 재시도 시각이 지난 RETRY_WAIT를 보낸다.
// - 모의 ERP가 장애(FAILURE)면 503 → RETRY_WAIT. 재시도 간격은 30초에서 두 배씩, 최대 10분, 횟수 제한 없음.
// - 같은 전표번호로 다시 보내도 ERP에는 한 건만 저장되고 requestCount만 늘어난다(멱등).
// - 반대 분개는 원 전표가 SENT일 때만 보낸다.

const SEND_INTERVAL_MS = 10_000
const BASE_RETRY_MS = 30_000
const MAX_RETRY_MS = 10 * 60_000

interface OutboxRow extends ErpOutboxItem {
  entryType: 'NORMAL' | 'REVERSAL'
  originalEntryNo: string | null
  /** 다음 전송 작업이 이 행을 볼 수 있는 시각(PENDING은 넣은 시각) */
  dueAt: number
}

interface ErpJournal {
  entryNo: string
  entryType: 'NORMAL' | 'REVERSAL'
  receivedAt: string
  requestCount: number
}

const outbox: OutboxRow[] = []
/** 모의 ERP가 받은 요청 수(실패 응답 포함)와 저장한 전표 */
const requestCounts = new Map<string, number>()
const erpJournals = new Map<string, ErpJournal>()
let lastTick = Date.now()

const iso = (ms: number) => dayjs(ms).format('YYYY-MM-DDTHH:mm:ssZ')

export function enqueueOutbox(entry: { journalEntryId: number; entryNo: string; entryType?: 'NORMAL' | 'REVERSAL'; originalEntryNo?: string | null }, at = Date.now()) {
  if (outbox.some((o) => o.journalEntryId === entry.journalEntryId)) return // 전표당 하나(UNIQUE)
  outbox.push({
    journalEntryId: entry.journalEntryId,
    entryNo: entry.entryNo,
    entryType: entry.entryType ?? 'NORMAL',
    originalEntryNo: entry.originalEntryNo ?? null,
    sendStatus: 'PENDING',
    retryCount: 0,
    sentAt: null,
    lastErrorMessage: null,
    nextRetryAt: null,
    dueAt: at,
  })
}

function send(row: OutboxRow, at: number) {
  requestCounts.set(row.entryNo, (requestCounts.get(row.entryNo) ?? 0) + 1)
  if (simModes.erp.mode === 'FAILURE') {
    row.retryCount += 1
    const wait = Math.min(BASE_RETRY_MS * 2 ** (row.retryCount - 1), MAX_RETRY_MS)
    row.sendStatus = 'RETRY_WAIT'
    row.lastErrorMessage = '503 ERP_UNAVAILABLE: 모의 ERP 일시 장애'
    row.dueAt = at + wait
    row.nextRetryAt = iso(row.dueAt)
    return
  }
  if (!erpJournals.has(row.entryNo)) {
    erpJournals.set(row.entryNo, { entryNo: row.entryNo, entryType: row.entryType, receivedAt: iso(at), requestCount: 0 })
  }
  row.sendStatus = 'SENT'
  row.sentAt = iso(at)
  row.nextRetryAt = null
}

/** 지난 시간만큼 10초 주기 전송 작업을 돌린다 */
export function advanceOutbox() {
  const now = Date.now()
  for (let tick = lastTick + SEND_INTERVAL_MS; tick <= now; tick += SEND_INTERVAL_MS) {
    const due = outbox
      .filter((o) => o.sendStatus !== 'SENT' && o.dueAt <= tick)
      .sort((a, b) => a.journalEntryId - b.journalEntryId)
    for (const row of due) {
      // 반대 분개는 원 전표가 전송된 뒤에만(이번 주기는 건너뜀, 횟수·시각 그대로)
      if (row.entryType === 'REVERSAL' && row.originalEntryNo) {
        const original = outbox.find((o) => o.entryNo === row.originalEntryNo)
        if (original && original.sendStatus !== 'SENT') continue
      }
      send(row, tick)
    }
    lastTick = tick
  }
}

export function outboxList(status: string | null): ErpOutboxItem[] {
  advanceOutbox()
  return outbox
    .filter((o) => !status || o.sendStatus === status)
    .sort((a, b) => b.journalEntryId - a.journalEntryId)
    .map(({ dueAt: _d, entryType: _t, originalEntryNo: _o, ...item }) => ({ ...item }))
}

/** IF-SIM-005 모의 ERP 수신 전표 */
export function receivedJournals(entryNo: string | null) {
  advanceOutbox()
  return [...erpJournals.values()]
    .filter((j) => !entryNo || j.entryNo === entryNo)
    .map((j) => ({ ...j, requestCount: requestCounts.get(j.entryNo) ?? 1 }))
    .sort((a, b) => b.receivedAt.localeCompare(a.receivedAt))
}

// 시드: 이미 승인된 결의의 전표는 승인 직후 전송됨
function seed() {
  for (const c of claims.values()) {
    if (c.claimStatus !== 'APPROVED' || !c.journalEntryId || !c.entryNo || !c.decidedAt) continue
    const at = dayjs(c.decidedAt).valueOf()
    enqueueOutbox({ journalEntryId: c.journalEntryId, entryNo: c.entryNo }, at)
    send(outbox[outbox.length - 1], at + SEND_INTERVAL_MS)
  }
}
seed()

// 실제 서버처럼 화면이 묻지 않아도 전송 작업이 돈다(조회 때만 돌리면 장애 중 시도가 빠져 버림)
setInterval(advanceOutbox, 1_000)
