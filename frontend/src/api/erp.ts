import { api } from './client'
import type { ErpOutboxItem, OutboxStatus, Page } from './types'

// ERP 전송 현황 (선택 기능, 백엔드 A, API-ERP-001). FINANCE 전용

/** API-ERP-001 전표별 ERP 전송 상태. 전송 작업이 10초마다 보내고, 실패하면 30초부터 두 배씩 최대 10분 간격으로 재시도 */
export async function getErpOutbox(query: { status?: OutboxStatus; page?: number; size?: number }): Promise<Page<ErpOutboxItem>> {
  const res = await api.get<Page<ErpOutboxItem>>('/erp-outbox', { params: query })
  return res.data
}

export const erpKeys = {
  all: ['erp-outbox'] as const,
  list: (query: object) => ['erp-outbox', query] as const,
}
