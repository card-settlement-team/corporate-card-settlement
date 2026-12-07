import { api } from './client'
import type { ApprovalBox, ApprovalItem, DecisionResponse, Page } from './types'

/** API-APV-001 결재함 (백엔드 B). PENDING = 결재 대기, DONE = 내가 처리한 결의 */
export async function getApprovals(box: ApprovalBox, page = 1, size = 50): Promise<Page<ApprovalItem>> {
  const res = await api.get<Page<ApprovalItem>>('/approvals', { params: { box, page, size } })
  return res.data
}

/**
 * API-APV-002 결의 승인 (백엔드 A). 승인과 전표 생성이 한 트랜잭션.
 * 멱등키를 받지 않는다. 다시 보내면 서버가 상태를 다시 확인해 409 CLAIM_NOT_SUBMITTED.
 */
export async function approveClaim(claimId: number): Promise<DecisionResponse> {
  const res = await api.post<DecisionResponse>(`/claims/${claimId}/approve`)
  return res.data
}

/** API-APV-003 결의 반려 (백엔드 A). 사유 1~500자 필수 */
export async function rejectClaim(claimId: number, reason: string): Promise<DecisionResponse> {
  const res = await api.post<DecisionResponse>(`/claims/${claimId}/reject`, { reason })
  return res.data
}

export const approvalKeys = {
  all: ['approvals'] as const,
  box: (box: ApprovalBox) => ['approvals', box] as const,
}
