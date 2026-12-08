import dayjs from 'dayjs'
import type { JournalEntryDetail, JournalLine } from '../api/types'
import { cardCompanyName } from '../lib/codes'
import { entriesFor } from './closing'
import { ACCOUNT_CODES, cardTransactions, claims } from './db'

// 가짜 전표. 승인된 결의의 전표 + 지난달 이전에는 마감 엔진이 쓰는 가짜 전표 1,200여 건.
// 승인 시 분개(API-APV-002): 차변 비용(공급가)·부가세대급금(부가세), 대변 미지급금(거래 금액).
// 반대 분개는 원 전표의 줄을 차변·대변을 바꿔 만든다(LED-02). 부가세 0원이면 부가세 줄을 만들지 않는다.

const EXPENSE_CODES = ['811', '812', '813', '814', '822', '830']
const accountName = (code: string) => ACCOUNT_CODES.find((a) => a.accountCode === code)?.accountName ?? code

function linesFor(
  items: { expense: string; total: number; cardTransactionId: number | null }[],
  departmentCode: string,
  cardCompanyCode: string,
  reverse: boolean,
): JournalLine[] {
  const lines: Omit<JournalLine, 'cardCompanyName'>[] = []
  const D = reverse ? 'C' : 'D'
  const C = reverse ? 'D' : 'C'
  for (const it of items) {
    const vat = Math.floor(it.total / 11)
    const supply = it.total - vat
    lines.push({ lineNo: 0, accountCode: it.expense, accountName: accountName(it.expense), debitCredit: D, amount: supply, departmentCode, cardCompanyCode, cardTransactionId: it.cardTransactionId })
    if (vat > 0) {
      lines.push({ lineNo: 0, accountCode: '135', accountName: accountName('135'), debitCredit: D, amount: vat, departmentCode, cardCompanyCode, cardTransactionId: it.cardTransactionId })
    }
    lines.push({ lineNo: 0, accountCode: '253', accountName: accountName('253'), debitCredit: C, amount: it.total, departmentCode, cardCompanyCode, cardTransactionId: it.cardTransactionId })
  }
  return lines.map((l, i) => ({ ...l, lineNo: i + 1, cardCompanyName: l.cardCompanyCode ? cardCompanyName(l.cardCompanyCode) : null }))
}

function totals(lines: JournalLine[]) {
  const debitTotal = lines.filter((l) => l.debitCredit === 'D').reduce((s, l) => s + l.amount, 0)
  const creditTotal = lines.filter((l) => l.debitCredit === 'C').reduce((s, l) => s + l.amount, 0)
  return { debitTotal, creditTotal, balanced: debitTotal === creditTotal }
}

function claimJournals(month: string): JournalEntryDetail[] {
  const list: JournalEntryDetail[] = []
  for (const c of claims.values()) {
    if (c.claimStatus !== 'APPROVED' || !c.journalEntryId || !c.entryNo) continue
    const accountingMonth = dayjs(c.items[0]?.transactedAt).format('YYYY-MM')
    if (accountingMonth !== month) continue
    const lines = linesFor(
      c.items.map((i) => ({ expense: i.accountCode ?? '811', total: i.totalAmount, cardTransactionId: i.cardTransactionId })),
      c.allocations[0]?.departmentCode ?? 'D110',
      'C01',
      false,
    )
    list.push({
      journalEntryId: c.journalEntryId,
      entryNo: c.entryNo,
      entryType: 'NORMAL',
      entryDate: dayjs(c.decidedAt ?? c.updatedAt).format('YYYY-MM-DD'),
      accountingMonth,
      claimId: c.claimId,
      originalEntryId: null,
      reversalCardTransactionId: null,
      reversalEntryIds: [],
      lines,
      ...totals(lines),
    })
  }
  return list
}

const syntheticCache = new Map<string, JournalEntryDetail[]>()

function syntheticJournals(month: string): JournalEntryDetail[] {
  if (month >= dayjs().format('YYYY-MM')) return []
  const cached = syntheticCache.get(month)
  if (cached) return cached
  const entries = entriesFor(month)
  const daysInMonth = dayjs(`${month}-01`).daysInMonth()
  const list: JournalEntryDetail[] = entries.map((e, i) => {
    const reverse = e.baseAmount < 0
    const lines = linesFor(
      [{ expense: EXPENSE_CODES[e.journalEntryId % EXPENSE_CODES.length], total: Math.abs(e.baseAmount), cardTransactionId: 900000 + i }],
      e.allocations[0].departmentCode,
      e.cardCompanyCode,
      reverse,
    )
    return {
      journalEntryId: e.journalEntryId,
      entryNo: e.entryNo,
      entryType: reverse ? 'REVERSAL' : 'NORMAL',
      entryDate: `${month}-${String(1 + (i % daysInMonth)).padStart(2, '0')}`,
      accountingMonth: month,
      claimId: 5000 + i,
      originalEntryId: null,
      reversalCardTransactionId: reverse ? 900000 + i : null,
      reversalEntryIds: [],
      lines,
      ...totals(lines),
    }
  })
  // 반대 분개는 바로 앞의 일반 전표를 원 전표로 이어 준다
  list.forEach((j, i) => {
    if (j.entryType !== 'REVERSAL') return
    const original = [...list.slice(0, i)].reverse().find((x) => x.entryType === 'NORMAL')
    if (original) {
      j.originalEntryId = original.journalEntryId
      j.claimId = original.claimId
      original.reversalEntryIds = [...original.reversalEntryIds, j.journalEntryId]
    }
  })
  syntheticCache.set(month, list)
  return list
}

export function journalsFor(month: string) {
  return [...claimJournals(month), ...syntheticJournals(month)].sort((a, b) =>
    a.entryDate === b.entryDate ? b.journalEntryId - a.journalEntryId : b.entryDate.localeCompare(a.entryDate),
  )
}

export function journalById(id: number): JournalEntryDetail | null {
  for (const c of claims.values()) {
    if (c.journalEntryId === id) {
      const month = dayjs(c.items[0]?.transactedAt).format('YYYY-MM')
      return claimJournals(month).find((j) => j.journalEntryId === id) ?? null
    }
  }
  // 가짜 전표 ID는 앞 4자리가 yymm
  const s = String(id)
  if (s.length >= 8) {
    const month = `20${s.slice(0, 2)}-${s.slice(2, 4)}`
    return syntheticJournals(month).find((j) => j.journalEntryId === id) ?? null
  }
  return null
}

/** 카드 거래가 있는지(전표 줄의 카드 거래 ID 확인용) */
export function hasCardTransaction(id: number) {
  return cardTransactions.some((t) => t.cardTransactionId === id)
}
