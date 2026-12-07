import { api } from './client'
import type { EntryType, JournalEntryDetail, JournalEntrySummary, Page, YearMonth } from './types'

// 전표 (백엔드 A, API-LED-001·002). FINANCE 전용

export interface JournalQuery {
  /** 귀속월 */
  month: YearMonth
  entryType?: EntryType
  page?: number
  size?: number
}

/** API-LED-001 귀속월별 전표 목록(차대 합계·일치 여부 포함) */
export async function getJournalEntries(query: JournalQuery): Promise<Page<JournalEntrySummary>> {
  const res = await api.get<Page<JournalEntrySummary>>('/journal-entries', { params: query })
  return res.data
}

/** API-LED-002 전표 상세(분개 줄, 원 전표·반대 분개 연결) */
export async function getJournalEntry(journalEntryId: number): Promise<JournalEntryDetail> {
  const res = await api.get<JournalEntryDetail>(`/journal-entries/${journalEntryId}`)
  return res.data
}

export const ledgerKeys = {
  all: ['journal-entries'] as const,
  list: (query: JournalQuery) => ['journal-entries', 'list', query] as const,
  detail: (id: number) => ['journal-entries', 'detail', id] as const,
}
