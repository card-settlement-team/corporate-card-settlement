import { idempotencyHeaders, sendWithIdempotency } from '../lib/idempotency'
import { api } from './client'
import type {
  Transfer,
  TransferDetail,
  TransferExecuteResponse,
  TransferList,
  TransferPreview,
  YearMonth,
} from './types'

// 카드 대금 이체 (백엔드 A, API-PAY-001~006)

/** API-PAY-005 이체 미리보기. 확인 창에 보여 줄 금액·계좌. 마감 확정 전이면 409 CLOSING_NOT_CONFIRMED */
export async function getTransferPreview(month: YearMonth): Promise<TransferPreview> {
  const res = await api.get<TransferPreview>('/transfers/preview', { params: { month } })
  return res.data
}

/**
 * API-PAY-001 이체 등록. 멱등키 필수(확인 창이 열릴 때 만든 키).
 * V9(DEC-45) 서버는 PENDING으로 등록만 하고(201) 다른 재무 담당자가 승인해야 은행으로 나간다.
 * V9 전 서버는 바로 은행에 요청한다(202, REQUESTED). 화면은 응답 status로 두 경우를 나눠 안내한다.
 * 시간 초과로 끝나도 '실패'로 보지 않고 이체 목록을 다시 조회한다(팀 합의 11/27).
 */
export function registerTransfer(billingMonth: YearMonth, idempotencyKey: string): Promise<TransferExecuteResponse> {
  return sendWithIdempotency(async () => {
    const res = await api.post<TransferExecuteResponse>(
      '/transfers',
      { billingMonth },
      { headers: idempotencyHeaders(idempotencyKey), timeout: 15_000 },
    )
    return res.data
  })
}

/**
 * API-PAY-006 이체 승인(DEC-45). 멱등키 필수(승인 확인 창이 열릴 때 만든 키). 202, 승인 커밋 뒤 서버가 은행을 부른다.
 * 403 SELF_TRANSFER_APPROVAL_NOT_ALLOWED(본인이 등록), 409 TRANSFER_NOT_APPROVABLE(이미 승인됨).
 */
export function approveTransfer(transferNo: string, idempotencyKey: string): Promise<Transfer> {
  return sendWithIdempotency(async () => {
    const res = await api.post<Transfer>(`/transfers/${transferNo}/approve`, null, {
      headers: idempotencyHeaders(idempotencyKey),
      timeout: 15_000,
    })
    return res.data
  })
}

/** API-PAY-002 이체 목록. processingCount(REQUESTED+PROCESSING)가 0이 아니면 3초마다 조회 */
export async function getTransfers(month: YearMonth): Promise<TransferList> {
  const res = await api.get<TransferList>('/transfers', { params: { month } })
  return res.data
}

/** API-PAY-003 이체 상세(요청·응답·재조회 이력) */
export async function getTransfer(transferNo: string): Promise<TransferDetail> {
  const res = await api.get<TransferDetail>(`/transfers/${transferNo}`)
  return res.data
}

/** API-PAY-004 [다시 조회]. PROCESSING·MANUAL_CHECK만. [다시 이체]는 없다(이중 지급 방지) */
export async function inquireTransfer(transferNo: string): Promise<Transfer> {
  const res = await api.post<Transfer>(`/transfers/${transferNo}/inquiry`)
  return res.data
}

export const transferKeys = {
  all: ['transfers'] as const,
  list: (month: YearMonth) => ['transfers', 'list', month] as const,
  preview: (month: YearMonth) => ['transfers', 'preview', month] as const,
  detail: (transferNo: string) => ['transfers', 'detail', transferNo] as const,
}
