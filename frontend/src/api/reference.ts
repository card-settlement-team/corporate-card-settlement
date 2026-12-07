import { api } from './client'
import type { AccountCode, Department } from './types'

/** API-COM-001 계정과목 목록. type을 주지 않으면 EXPENSE(비용)만. */
export async function getAccountCodes(type?: AccountCode['accountType']): Promise<AccountCode[]> {
  const res = await api.get<{ items: AccountCode[] }>('/account-codes', { params: type ? { type } : undefined })
  return res.data.items
}

/** API-COM-002 부서 목록(배부 나누기에서 고를 부서) */
export async function getDepartments(): Promise<Department[]> {
  const res = await api.get<{ items: Department[] }>('/departments')
  return res.data.items
}

// 기준 정보는 자주 바뀌지 않으니 오래 캐시한다.
export const referenceKeys = {
  accountCodes: ['reference', 'account-codes'] as const,
  departments: ['reference', 'departments'] as const,
}

export const REFERENCE_STALE_MS = 10 * 60_000
