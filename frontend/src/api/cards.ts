import { api } from './client'
import type { CardTransaction, IsoDate, Page } from './types'

export interface MyCardTransactionQuery {
  /** 거래일 시작 */
  from: IsoDate
  /** 거래일 끝(포함) */
  to: IsoDate
  /** false면 결의에 안 담긴 승인 내역만 */
  claimed?: boolean
  page?: number
  size?: number
}

/** API-CARD-001 내 카드 사용 내역 */
export async function getMyCardTransactions(query: MyCardTransactionQuery): Promise<Page<CardTransaction>> {
  const res = await api.get<Page<CardTransaction>>('/card-transactions/my', { params: query })
  return res.data
}

export const cardKeys = {
  all: ['card-transactions'] as const,
  my: (query: MyCardTransactionQuery) => ['card-transactions', 'my', query] as const,
}

export interface CollectResult {
  requestedFrom: string
  requestedTo: string
  /** 카드사에서 받은 전체 건수(저장하지 않은 건 포함) */
  receivedCount: number
  /** 새로 저장한 건수 */
  savedCount: number
  /** 이미 있어 건너뛴 건수(UNIQUE) */
  duplicateCount: number
}

/** API-CARD-002 카드 내역 즉시 수신(관리자, 시연용). 5분 주기를 기다리지 않고 바로 받는다 */
export async function collectCardTransactions(): Promise<CollectResult> {
  const res = await api.post<CollectResult>('/admin/card-transactions/collect')
  return res.data
}
