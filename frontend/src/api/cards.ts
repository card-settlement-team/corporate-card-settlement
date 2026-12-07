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
