import { api } from './client'
import type { AllocationResult, ClosingState, IsoDate, ReconResult, YearMonth } from './types'

// 월 마감·대사 (백엔드 A, API-CLS-001~003, API-RCN-001~003)

/** API-CLS-001 월 마감 실행·다시 실행. 202로 바로 돌아오고, 진행은 API-CLS-002를 3초마다 조회 */
export async function runClosing(month: YearMonth): Promise<ClosingState> {
  const res = await api.post<ClosingState>(`/closings/${month}/runs`)
  return res.data
}

/** API-CLS-002 월 마감 상태. 실행한 적이 없으면 OPEN */
export async function getClosing(month: YearMonth): Promise<ClosingState> {
  const res = await api.get<ClosingState>(`/closings/${month}`)
  return res.data
}

/** API-CLS-003 부서 배부 결과. departmentCode를 주면 그 부서의 전표별 내역 */
export async function getAllocations(
  month: YearMonth,
  query: { departmentCode?: string; page?: number; size?: number } = {},
): Promise<AllocationResult> {
  const res = await api.get<AllocationResult>(`/closings/${month}/allocations`, { params: query })
  return res.data
}

/** API-RCN-001 카드사 청구 대사 결과(마감 실행 안에서 돈다). runNo가 없으면 최근 회차 */
export async function getCardBillRecon(month: YearMonth, runNo?: number): Promise<ReconResult> {
  const res = await api.get<ReconResult>('/reconciliations/card-bills', { params: { month, runNo } })
  return res.data
}

/** API-RCN-002 은행 이체 대사 실행(새 회차) */
export async function runBankTransferRecon(date: IsoDate): Promise<ReconResult> {
  const res = await api.post<ReconResult>('/reconciliations/bank-transfers', null, { params: { date } })
  return res.data
}

/** API-RCN-003 은행 이체 대사 결과 */
export async function getBankTransferRecon(date: IsoDate, runNo?: number): Promise<ReconResult> {
  const res = await api.get<ReconResult>('/reconciliations/bank-transfers', { params: { date, runNo } })
  return res.data
}

export const closingKeys = {
  all: ['closings'] as const,
  state: (month: YearMonth) => ['closings', month] as const,
  allocations: (month: YearMonth, departmentCode?: string) => ['closings', month, 'allocations', departmentCode ?? 'all'] as const,
}

export const reconKeys = {
  all: ['reconciliations'] as const,
  cardBill: (month: YearMonth, runNo?: number) => ['reconciliations', 'card-bills', month, runNo ?? 'latest'] as const,
  bank: (date: IsoDate, runNo?: number) => ['reconciliations', 'bank-transfers', date, runNo ?? 'latest'] as const,
}
