import { idempotencyHeaders, sendWithIdempotency } from '../lib/idempotency'
import { api } from './client'
import type { BudgetItem, BudgetTransferRequest, BudgetTransferResponse, YearMonth } from './types'

// 부서 예산 (선택 기능, API-BUD-001 백엔드 B, API-BUD-002 백엔드 A). FINANCE 전용

/** API-BUD-001 부서별 월 예산·사용액·잔액. 그 달 예산 행이 있는 부서만 나온다 */
export async function getBudgets(month: YearMonth): Promise<BudgetItem[]> {
  const res = await api.get<{ items: BudgetItem[] }>('/budgets', { params: { month } })
  return res.data.items
}

/**
 * API-BUD-002 부서 간 예산 이동(DEC-43). 멱등키 필수(이동 창이 열릴 때 만든 키).
 * 예산액은 그대로 두고 잔액만 옮긴다. 400 INVALID_REQUEST, 404 BUDGET_NOT_FOUND, 409 BUDGET_INSUFFICIENT·LOCK_TIMEOUT
 */
export function transferBudget(body: BudgetTransferRequest, idempotencyKey: string): Promise<BudgetTransferResponse> {
  return sendWithIdempotency(async () => {
    const res = await api.post<BudgetTransferResponse>('/budget-transfers', body, { headers: idempotencyHeaders(idempotencyKey) })
    return res.data
  })
}

export const budgetKeys = {
  all: ['budgets'] as const,
  month: (month: YearMonth) => ['budgets', month] as const,
}
