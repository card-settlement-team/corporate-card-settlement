import { idempotencyHeaders, sendWithIdempotency } from '../lib/idempotency'
import { api } from './client'
import type { ApproverPreview, ClaimDetail, ClaimRequest } from './types'

/** API-CLM-001 결의 임시 저장(생성). 멱등키 필수. 201 */
export function createClaim(body: ClaimRequest, idempotencyKey: string): Promise<ClaimDetail> {
  return sendWithIdempotency(async () => {
    const res = await api.post<ClaimDetail>('/claims', body, { headers: idempotencyHeaders(idempotencyKey) })
    return res.data
  })
}

/** API-CLM-002 결의 수정. DRAFT·REJECTED만. REJECTED를 고치면 DRAFT가 된다. */
export async function updateClaim(claimId: number, body: ClaimRequest): Promise<ClaimDetail> {
  const res = await api.put<ClaimDetail>(`/claims/${claimId}`, body)
  return res.data
}

/** API-CLM-003 결의 상신. 멱등키 필수. 결재자는 서버가 조직도로 정한다. */
export function submitClaim(claimId: number, idempotencyKey: string): Promise<ClaimDetail> {
  return sendWithIdempotency(async () => {
    const res = await api.post<ClaimDetail>(`/claims/${claimId}/submit`, null, {
      headers: idempotencyHeaders(idempotencyKey),
    })
    return res.data
  })
}

/** API-CLM-006 결의 상세 */
export async function getClaim(claimId: number): Promise<ClaimDetail> {
  const res = await api.get<ClaimDetail>(`/claims/${claimId}`)
  return res.data
}

/** API-CLM-007 예상 결재자(안내용. 실제 결재자는 상신 때 서버가 정함) */
export async function getApproverPreview(): Promise<ApproverPreview> {
  const res = await api.get<ApproverPreview>('/claims/approver-preview')
  return res.data
}

export const claimKeys = {
  all: ['claims'] as const,
  detail: (claimId: number) => ['claims', 'detail', claimId] as const,
  approverPreview: ['claims', 'approver-preview'] as const,
}
