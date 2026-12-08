import dayjs from 'dayjs'
import { delay, http, HttpResponse } from 'msw'
import type {
  ApprovalItem,
  ClaimRequest,
  DecisionResponse,
  FieldError,
  LoginRequest,
  LoginResponse,
  Page,
} from '../api/types'
import { MOCK_PASSWORD, MOCK_USERS, homeSummaryFor, type MockUser } from './data'
import {
  ACCOUNT_CODES,
  departmentName,
  ADMIN_MEMBERS,
  memberRoles,
  DEPARTMENTS,
  addHistory,
  allocationsWithNames,
  approverFor,
  cardTransactions,
  claimedBy,
  claims,
  collectFromCardCompany,
  createSimTransaction,
  errorBody,
  idemKey,
  idempotency,
  isCanceled,
  newClaimId,
  now,
  recentApprovals,
  SIM_CARDS,
  toCardTransaction,
  toClaimDetail,
  type MockClaim,
} from './db'
import { allocationResult, cardBillRecon, closingState, homeClosingInfo, startClosing } from './closing'
import { addAudit, auditHistories, loginState, recordLoginFailure, resetLoginFailure } from './accounts'
import { budgets, chargeBudgetForClaim, transferBudget } from './budget'
import { enqueueOutbox, outboxList, receivedJournals } from './erp'
import { journalById, journalsFor } from './ledger'
import { simModes } from './sim'
import {
  advanceTransfers,
  approveTransfer,
  bankRecon,
  bankReconMismatchTotal,
  executeTransfers,
  manualInquiry,
  runBankRecon,
  transferDetail,
  transferList,
  transferPreview,
  transfers,
} from './transfers'

// API 명세서의 예시 응답·오류 코드대로 동작하는 가짜 API.
// 화면을 하나 만들 때마다 그 화면이 쓰는 API를 여기에 더한다.

const TOKEN_PREFIX = 'mock-token-'

function error(status: number, code: string, message: string, fieldErrors: FieldError[] | null = null) {
  return HttpResponse.json(errorBody(code, message, fieldErrors), { status })
}

/** Authorization 헤더로 가짜 사용자를 찾는다. 없으면 null → 401 */
function currentUser(request: Request): MockUser | null {
  const auth = request.headers.get('Authorization') ?? ''
  const token = auth.replace(/^Bearer /, '')
  if (!token.startsWith(TOKEN_PREFIX)) return null
  const id = Number(token.slice(TOKEN_PREFIX.length))
  return MOCK_USERS.find((u) => u.id === id) ?? null
}

const unauthorized = () => error(401, 'UNAUTHORIZED', '로그인이 필요합니다.')
const forbidden = () => error(403, 'FORBIDDEN', '이 기능을 사용할 권한이 없습니다.')

/**
 * 멱등 처리(API 명세서 공통 규칙). 같은 키·같은 요청이면 처음 응답, 같은 키·다른 요청이면 409.
 * 2xx만 저장하고 4xx·5xx는 저장하지 않는다(DEC-15).
 */
async function withIdempotency(
  request: Request,
  user: MockUser,
  path: string,
  bodyText: string,
  handle: () => Promise<Response> | Response,
): Promise<Response> {
  const key = request.headers.get('Idempotency-Key')
  if (!key) {
    return error(400, 'INVALID_REQUEST', '입력값을 확인해 주세요.', [
      { field: 'Idempotency-Key', message: '필수입니다.' },
    ])
  }
  const recordKey = idemKey(user.id, path, key)
  const saved = idempotency.get(recordKey)
  if (saved) {
    if (saved.requestHash !== bodyText) {
      return error(409, 'IDEMPOTENCY_KEY_REUSED', '이미 다른 내용으로 처리된 요청입니다. 화면을 새로 열어 다시 시도해 주세요.')
    }
    return HttpResponse.json(saved.body as object, { status: saved.status, headers: { 'Idempotent-Replayed': 'true' } })
  }
  const res = await handle()
  if (res.status >= 200 && res.status < 300) {
    idempotency.set(recordKey, { requestHash: bodyText, status: res.status, body: await res.clone().json() })
  }
  return res
}

/** 결의 생성·수정 공통 검사. 통과하면 null */
function validateClaimItems(user: MockUser, body: ClaimRequest, claimId: number | null): Response | null {
  if (!body.items || body.items.length === 0) {
    return error(400, 'INVALID_REQUEST', '입력값을 확인해 주세요.', [{ field: 'items', message: '1건 이상 담아 주세요.' }])
  }
  const months = new Set<string>()
  for (const [i, item] of body.items.entries()) {
    const tx = cardTransactions.find((t) => t.cardTransactionId === item.cardTransactionId)
    if (!tx || tx.transactionType !== 'APPROVAL') {
      return error(400, 'INVALID_REQUEST', '입력값을 확인해 주세요.', [
        { field: `items[${i}].cardTransactionId`, message: '승인 내역만 담을 수 있습니다.' },
      ])
    }
    if (tx.ownerId !== user.id) return error(403, 'NOT_CARD_OWNER', '본인 카드 내역만 결의할 수 있습니다.')
    const owner = claimedBy.get(tx.cardTransactionId)
    if (owner && owner !== claimId) {
      return error(409, 'CARD_TRANSACTION_ALREADY_CLAIMED', '이미 다른 결의에 담긴 카드 내역입니다.')
    }
    months.add(dayjs(tx.transactedAt).format('YYYY-MM'))
  }
  if (months.size > 1) {
    return error(409, 'CLAIM_SPANS_MONTHS', '서로 다른 달의 카드 내역이 담겨 있습니다. 달별로 나눠 결의해 주세요.')
  }
  return null
}

/** 요청 본문을 결의에 반영(항목·배부·합계) */
function applyClaimBody(claim: MockClaim, user: MockUser, body: ClaimRequest) {
  // 이전에 담았던 내역 풀기
  for (const item of claim.items) claimedBy.delete(item.cardTransactionId)
  claim.items = body.items.map((item, i) => {
    const tx = cardTransactions.find((t) => t.cardTransactionId === item.cardTransactionId)!
    claimedBy.set(tx.cardTransactionId, claim.claimId)
    const account = ACCOUNT_CODES.find((a) => a.accountCode === item.accountCode)
    return {
      claimItemId: claim.claimId * 100 + i,
      cardTransactionId: tx.cardTransactionId,
      transactedAt: tx.transactedAt,
      merchantName: tx.merchantName,
      totalAmount: tx.totalAmount,
      accountCode: account?.accountCode ?? null,
      accountName: account?.accountName ?? null,
      purpose: item.purpose?.trim() ? item.purpose.trim() : null,
    }
  })
  claim.totalAmount = claim.items.reduce((sum, item) => sum + item.totalAmount, 0)
  claim.allocations = allocationsWithNames(
    body.allocations && body.allocations.length > 0
      ? body.allocations
      : [{ departmentCode: user.departmentCode, rate: 100 }],
  )
  claim.updatedAt = now()
}

export const handlers = [
  // API-AUTH-001 로그인
  http.post('/api/auth/login', async ({ request }) => {
    await delay(300)
    const body = (await request.json()) as LoginRequest
    const user = MOCK_USERS.find((u) => u.loginId === body.loginId)
    // 검사 순서(DEC-47): 사용자 없음 → LOGIN_FAILED(횟수 안 셈) → 잠김 → ACCOUNT_LOCKED(비밀번호 안 봄) → 틀림 → 횟수 +1
    if (!user) return error(401, 'LOGIN_FAILED', '아이디 또는 비밀번호가 올바르지 않습니다.')
    const locked = () => error(401, 'ACCOUNT_LOCKED', '로그인 5회 실패로 잠긴 계정입니다. 관리자에게 잠금 해제를 요청해 주세요.')
    if (loginState(user.id).lockedAt) return locked()
    if (body.password !== MOCK_PASSWORD) {
      return recordLoginFailure(user) ? locked() : error(401, 'LOGIN_FAILED', '아이디 또는 비밀번호가 올바르지 않습니다.')
    }
    resetLoginFailure(user.id)
    const { loginId: _loginId, ...loginUser } = user
    const res: LoginResponse = { accessToken: `${TOKEN_PREFIX}${user.id}`, expiresIn: 7200, user: loginUser }
    return HttpResponse.json(res)
  }),

  // API-HOME-001 홈 요약
  http.get('/api/home/summary', async ({ request }) => {
    await delay(200)
    const user = currentUser(request)
    if (!user) return unauthorized()
    const summary = homeSummaryFor(user)
    const monthStart = dayjs().startOf('month')
    const mine = cardTransactions.filter((t) => t.ownerId === user.id && dayjs(t.transactedAt).isAfter(monthStart))
    summary.monthlyUsageAmount = mine
      .filter((t) => t.transactionType === 'APPROVAL' && !isCanceled(t))
      .reduce((sum, t) => sum + t.totalAmount, 0)
    if (summary.pendingApprovalCount !== null) {
      summary.pendingApprovalCount = [...claims.values()].filter(
        (c) => c.approverId === user.id && c.claimStatus === 'SUBMITTED',
      ).length
    }
    if (summary.closingStatus !== null) {
      advanceTransfers()
      const info = homeClosingInfo()
      summary.closingMonth = info.closingMonth
      summary.closingStatus = info.closingStatus
      summary.reconMismatchCount = info.mismatch + bankReconMismatchTotal()
      summary.processingTransferCount = transfers.filter((t) => t.status === 'REQUESTED' || t.status === 'PROCESSING').length
    }
    summary.unclaimedCount = cardTransactions.filter(
      (t) => t.ownerId === user.id && t.transactionType === 'APPROVAL' && !isCanceled(t) && !claimedBy.has(t.cardTransactionId),
    ).length
    return HttpResponse.json(summary)
  }),

  // API-COM-001 계정과목
  http.get('/api/account-codes', async ({ request }) => {
    await delay(150)
    if (!currentUser(request)) return unauthorized()
    const type = new URL(request.url).searchParams.get('type') ?? 'EXPENSE'
    return HttpResponse.json({ items: ACCOUNT_CODES.filter((a) => a.accountType === type) })
  }),

  // API-COM-002 부서 목록
  http.get('/api/departments', async ({ request }) => {
    await delay(150)
    if (!currentUser(request)) return unauthorized()
    return HttpResponse.json({
      items: DEPARTMENTS.map(({ managerId: _m, ...d }) => d),
    })
  }),

  // API-CARD-001 내 카드 사용 내역
  http.get('/api/card-transactions/my', async ({ request }) => {
    await delay(300)
    const user = currentUser(request)
    if (!user) return unauthorized()
    const params = new URL(request.url).searchParams
    const from = dayjs(params.get('from'))
    const to = dayjs(params.get('to')).endOf('day')
    const claimedParam = params.get('claimed')
    const page = Number(params.get('page') ?? 1)
    const size = Math.min(Number(params.get('size') ?? 20), 100)

    const rows = cardTransactions
      .filter((t) => t.ownerId === user.id)
      .filter((t) => !dayjs(t.transactedAt).isBefore(from) && !dayjs(t.transactedAt).isAfter(to))
      .filter((t) =>
        claimedParam === 'false'
          ? t.transactionType === 'APPROVAL' && !claimedBy.has(t.cardTransactionId)
          : true,
      )
      .sort((a, b) => b.transactedAt.localeCompare(a.transactedAt))
      .map(toCardTransaction)

    const res: Page<(typeof rows)[number]> = {
      page,
      size,
      totalCount: rows.length,
      items: rows.slice((page - 1) * size, page * size),
    }
    return HttpResponse.json(res)
  }),

  // API-CLM-007 예상 결재자 (/api/claims/:claimId보다 먼저)
  http.get('/api/claims/approver-preview', async ({ request }) => {
    await delay(150)
    const user = currentUser(request)
    if (!user) return unauthorized()
    return HttpResponse.json({ approver: approverFor(user) })
  }),

  // API-CLM-005 내 결의 현황 (/api/claims/:claimId보다 먼저)
  http.get('/api/claims/my', async ({ request }) => {
    await delay(250)
    const user = currentUser(request)
    if (!user) return unauthorized()
    const q = new URL(request.url).searchParams
    const status = q.get('status')
    const page = Number(q.get('page') ?? 1)
    const size = Math.min(Number(q.get('size') ?? 20), 100)
    const mine = [...claims.values()]
      .filter((c) => c.writerId === user.id && (!status || c.claimStatus === status))
      .sort((a, b) => b.updatedAt.localeCompare(a.updatedAt))
    const items = mine.map((c) => {
      const d = toClaimDetail(c, user.id)
      return {
        claimId: d.claimId,
        claimStatus: d.claimStatus,
        totalAmount: d.totalAmount,
        itemCount: d.items.length,
        approverName: d.approver?.name ?? null,
        journalEntryId: d.journalEntryId,
        entryNo: d.entryNo,
        deletable: d.deletable,
        lastRejectReason: d.lastRejectReason,
        updatedAt: d.updatedAt,
      }
    })
    return HttpResponse.json({ page, size, totalCount: items.length, items: items.slice((page - 1) * size, page * size) })
  }),

  // API-CLM-004 결의 삭제 (한 번도 상신하지 않은 DRAFT만)
  http.delete('/api/claims/:claimId', async ({ request, params }) => {
    await delay(300)
    const user = currentUser(request)
    if (!user) return unauthorized()
    const claim = claims.get(Number(params.claimId))
    if (!claim) return error(404, 'CLAIM_NOT_FOUND', '결의를 찾을 수 없습니다.')
    if (claim.writerId !== user.id) return error(403, 'NOT_CLAIM_WRITER', '본인이 작성한 결의만 수정할 수 있습니다.')
    if (!toClaimDetail(claim, user.id).deletable) {
      return error(409, 'CLAIM_NOT_DELETABLE', '상신한 적이 있는 결의는 삭제할 수 없습니다.')
    }
    for (const item of claim.items) claimedBy.delete(item.cardTransactionId)
    claims.delete(claim.claimId)
    return new HttpResponse(null, { status: 204 })
  }),

  // API-CLM-001 결의 임시 저장(생성)
  http.post('/api/claims', async ({ request }) => {
    await delay(400)
    const user = currentUser(request)
    if (!user) return unauthorized()
    const bodyText = await request.text()
    return withIdempotency(request, user, '/api/claims', bodyText, () => {
      const body = JSON.parse(bodyText) as ClaimRequest
      const invalid = validateClaimItems(user, body, null)
      if (invalid) return invalid
      const claimId = newClaimId()
      const claim: MockClaim = {
        claimId,
        claimStatus: 'DRAFT',
        writerId: user.id,
        approverId: null,
        writer: { id: user.id, name: user.name },
        approver: null,
        totalAmount: 0,
        items: [],
        allocations: [],
        journalEntryId: null,
        entryNo: null,
        deletable: true,
        lastRejectReason: null,
        history: [],
        updatedAt: now(),
        submittedAt: null,
        decidedAt: null,
      }
      applyClaimBody(claim, user, body)
      claims.set(claimId, claim)
      return HttpResponse.json(toClaimDetail(claim, user.id), { status: 201 })
    })
  }),

  // API-CLM-002 결의 수정
  http.put('/api/claims/:claimId', async ({ request, params }) => {
    await delay(300)
    const user = currentUser(request)
    if (!user) return unauthorized()
    const claim = claims.get(Number(params.claimId))
    if (!claim) return error(404, 'CLAIM_NOT_FOUND', '결의를 찾을 수 없습니다.')
    if (claim.writerId !== user.id) return error(403, 'NOT_CLAIM_WRITER', '본인이 작성한 결의만 수정할 수 있습니다.')
    if (claim.claimStatus !== 'DRAFT' && claim.claimStatus !== 'REJECTED') {
      return error(409, 'CLAIM_NOT_EDITABLE', '상신했거나 승인된 결의는 수정할 수 없습니다.')
    }
    const body = (await request.json()) as ClaimRequest
    const invalid = validateClaimItems(user, body, claim.claimId)
    if (invalid) return invalid
    applyClaimBody(claim, user, body)
    claim.claimStatus = 'DRAFT'
    return HttpResponse.json(toClaimDetail(claim, user.id))
  }),

  // API-CLM-003 결의 상신
  http.post('/api/claims/:claimId/submit', async ({ request, params }) => {
    await delay(500)
    const user = currentUser(request)
    if (!user) return unauthorized()
    const claimId = Number(params.claimId)
    return withIdempotency(request, user, `/api/claims/${claimId}/submit`, String(claimId), () => {
      const claim = claims.get(claimId)
      if (!claim) return error(404, 'CLAIM_NOT_FOUND', '결의를 찾을 수 없습니다.')
      if (claim.writerId !== user.id) return error(403, 'NOT_CLAIM_WRITER', '본인이 작성한 결의만 수정할 수 있습니다.')
      if (claim.claimStatus !== 'DRAFT') {
        return error(409, 'CLAIM_NOT_SUBMITTABLE', '작성 중인 결의만 상신할 수 있습니다.')
      }
      const fieldErrors: FieldError[] = []
      claim.items.forEach((item, i) => {
        if (!item.accountCode) fieldErrors.push({ field: `items[${i}].accountCode`, message: '계정과목을 선택해 주세요.' })
        if (!item.purpose) fieldErrors.push({ field: `items[${i}].purpose`, message: '용도를 입력해 주세요.' })
      })
      if (fieldErrors.length > 0) return error(400, 'INVALID_REQUEST', '입력값을 확인해 주세요.', fieldErrors)
      const rateSum = claim.allocations.reduce((sum, a) => sum + a.rate, 0)
      if (rateSum !== 100) {
        return error(400, 'ALLOCATION_RATE_SUM_INVALID', '부서 배부 비율의 합계는 100이어야 합니다.')
      }
      const hasCanceled = claim.items.some((item) => {
        const tx = cardTransactions.find((t) => t.cardTransactionId === item.cardTransactionId)
        return tx ? isCanceled(tx) : false
      })
      if (hasCanceled) {
        return error(409, 'CLAIM_HAS_CANCELED_TRANSACTION', '취소된 카드 내역이 담겨 있습니다. 취소된 내역을 빼고 다시 상신해 주세요.')
      }
      const approver = approverFor(user)
      if (!approver) {
        return error(409, 'APPROVER_NOT_FOUND', '결재할 부서장이 지정되어 있지 않습니다. 관리자에게 문의해 주세요.')
      }
      claim.claimStatus = 'SUBMITTED'
      claim.approverId = approver.id
      claim.approver = { id: approver.id, name: approver.name }
      claim.updatedAt = now()
      claim.submittedAt = now()
      claim.decidedAt = null
      addHistory(claim, { actionType: 'SUBMIT', actorName: user.name, reason: null, actedAt: now() })
      return HttpResponse.json(toClaimDetail(claim, user.id))
    })
  }),

  // API-CLM-006 결의 상세
  http.get('/api/claims/:claimId', async ({ request, params }) => {
    await delay(200)
    const user = currentUser(request)
    if (!user) return unauthorized()
    const claim = claims.get(Number(params.claimId))
    if (!claim) return error(404, 'CLAIM_NOT_FOUND', '결의를 찾을 수 없습니다.')
    const allowed =
      claim.writerId === user.id || claim.approverId === user.id || user.roles.includes('FINANCE')
    if (!allowed) return error(403, 'FORBIDDEN', '이 기능을 사용할 권한이 없습니다.')
    return HttpResponse.json(toClaimDetail(claim, user.id))
  }),

  // API-APV-001 결재함. PENDING = 내가 결재자인 SUBMITTED, DONE = 내가 승인·반려한 결의
  http.get('/api/approvals', async ({ request }) => {
    await delay(250)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('APPROVER')) return error(403, 'FORBIDDEN', '이 기능을 사용할 권한이 없습니다.')
    const params = new URL(request.url).searchParams
    const box = params.get('box') ?? 'PENDING'
    const page = Number(params.get('page') ?? 1)
    const size = Math.min(Number(params.get('size') ?? 20), 100)
    const mine = [...claims.values()].filter((c) => c.approverId === user.id)
    const list =
      box === 'DONE'
        ? mine
            .filter((c) => c.decidedAt && (c.claimStatus === 'APPROVED' || c.claimStatus === 'REJECTED'))
            .sort((a, b) => b.decidedAt!.localeCompare(a.decidedAt!))
        : mine.filter((c) => c.claimStatus === 'SUBMITTED').sort((a, b) => a.submittedAt!.localeCompare(b.submittedAt!))
    const items: ApprovalItem[] = list.map((c) => {
      const writer = MOCK_USERS.find((u) => u.id === c.writerId)
      const first = c.items[0]
      const more = c.items.length > 1 ? ` 외 ${c.items.length - 1}건` : ''
      return {
        claimId: c.claimId,
        writerName: c.writer.name,
        writerDepartmentName: writer?.departmentName ?? '',
        totalAmount: c.totalAmount,
        itemCount: c.items.length,
        claimStatus: c.claimStatus,
        summary: `${first?.merchantName ?? ''}${more} · ${first?.purpose ?? ''}`,
        submittedAt: c.submittedAt!,
        decidedAt: c.decidedAt,
        approvable: c.writerId !== user.id,
      }
    })
    const res: Page<ApprovalItem> = { page, size, totalCount: items.length, items: items.slice((page - 1) * size, page * size) }
    return HttpResponse.json(res)
  }),

  // API-APV-002 결의 승인 (검사 순서 DEC-30)
  http.post('/api/claims/:claimId/approve', async ({ request, params }) => {
    await delay(500)
    const user = currentUser(request)
    if (!user) return unauthorized()
    const claim = claims.get(Number(params.claimId))
    if (!claim) return error(404, 'CLAIM_NOT_FOUND', '결의를 찾을 수 없습니다.')
    if (claim.writerId === user.id) return error(403, 'SELF_APPROVAL_NOT_ALLOWED', '본인이 작성한 결의는 승인할 수 없습니다.')
    if (claim.approverId !== user.id) return error(403, 'NOT_CLAIM_APPROVER', '이 결의의 결재자가 아닙니다.')
    if (claim.claimStatus !== 'SUBMITTED') return error(409, 'CLAIM_NOT_SUBMITTED', '이미 승인 또는 반려된 결의입니다.')
    const hasCanceled = claim.items.some((item) => {
      const tx = cardTransactions.find((t) => t.cardTransactionId === item.cardTransactionId)
      return tx ? isCanceled(tx) : false
    })
    if (hasCanceled) {
      return error(409, 'CLAIM_HAS_CANCELED_TRANSACTION', '취소된 카드 내역이 담겨 있습니다. 반려 후 수정해 주세요.')
    }
    // 예산 차감(DEC-46). 실패하면 승인 전체가 취소되고 결의는 상신 상태로 남는다
    const charged = chargeBudgetForClaim(claim)
    if (!charged.ok) return error(charged.status, charged.code, charged.message)
    const decidedAt = now()
    claim.claimStatus = 'APPROVED'
    claim.decidedAt = decidedAt
    claim.updatedAt = decidedAt
    claim.journalEntryId = 80 + claim.claimId
    claim.entryNo = `JE${dayjs().format('YYYYMMDD')}${String(claim.journalEntryId).padStart(6, '0')}`
    addHistory(claim, { actionType: 'APPROVE', actorName: user.name, reason: null, actedAt: decidedAt })
    // 같은 트랜잭션에서 ERP 아웃박스 행(DEC-40)
    enqueueOutbox({ journalEntryId: claim.journalEntryId, entryNo: claim.entryNo })
    const res: DecisionResponse = {
      claimId: claim.claimId,
      claimStatus: 'APPROVED',
      journalEntryId: claim.journalEntryId,
      entryNo: claim.entryNo,
      decidedAt,
    }
    return HttpResponse.json(res)
  }),

  // API-APV-003 결의 반려 (사유 1~500자)
  http.post('/api/claims/:claimId/reject', async ({ request, params }) => {
    await delay(400)
    const user = currentUser(request)
    if (!user) return unauthorized()
    const claim = claims.get(Number(params.claimId))
    if (!claim) return error(404, 'CLAIM_NOT_FOUND', '결의를 찾을 수 없습니다.')
    if (claim.writerId === user.id) return error(403, 'SELF_APPROVAL_NOT_ALLOWED', '본인이 작성한 결의는 승인할 수 없습니다.')
    if (claim.approverId !== user.id) return error(403, 'NOT_CLAIM_APPROVER', '이 결의의 결재자가 아닙니다.')
    if (claim.claimStatus !== 'SUBMITTED') return error(409, 'CLAIM_NOT_SUBMITTED', '이미 승인 또는 반려된 결의입니다.')
    const body = (await request.json().catch(() => ({}))) as { reason?: string }
    const reason = body.reason?.trim() ?? ''
    if (reason.length < 1 || reason.length > 500) {
      return error(400, 'INVALID_REQUEST', '입력값을 확인해 주세요.', [
        { field: 'reason', message: reason.length === 0 ? '반려 사유는 필수입니다.' : '500자 이내로 적어 주세요.' },
      ])
    }
    const decidedAt = now()
    claim.claimStatus = 'REJECTED'
    claim.decidedAt = decidedAt
    claim.updatedAt = decidedAt
    claim.lastRejectReason = reason
    addHistory(claim, { actionType: 'REJECT', actorName: user.name, reason, actedAt: decidedAt })
    const res: DecisionResponse = { claimId: claim.claimId, claimStatus: 'REJECTED', journalEntryId: null, entryNo: null, decidedAt }
    return HttpResponse.json(res)
  }),

  // ── 월 마감 (API-CLS-001~003) ──
  http.post('/api/closings/:month/runs', async ({ request, params }) => {
    await delay(400)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('FINANCE')) return forbidden()
    const result = startClosing(String(params.month))
    if (!result.ok) {
      const fieldErrors = result.code === 'INVALID_REQUEST' ? [{ field: 'month', message: 'YYYY-MM 형식이어야 합니다.' }] : null
      return error(result.status, result.code, result.message, fieldErrors)
    }
    return HttpResponse.json(result.state, { status: 202 })
  }),

  http.get('/api/closings/:month', async ({ request, params }) => {
    await delay(150)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('FINANCE')) return forbidden()
    const month = String(params.month)
    if (!/^\d{4}-(0[1-9]|1[0-2])$/.test(month)) {
      return error(400, 'INVALID_REQUEST', '입력값을 확인해 주세요.', [{ field: 'month', message: 'YYYY-MM 형식이어야 합니다.' }])
    }
    return HttpResponse.json(closingState(month))
  }),

  http.get('/api/closings/:month/allocations', async ({ request, params }) => {
    await delay(250)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('FINANCE')) return forbidden()
    const q = new URL(request.url).searchParams
    return HttpResponse.json(
      allocationResult(
        String(params.month),
        q.get('departmentCode'),
        Number(q.get('page') ?? 1),
        Math.min(Number(q.get('size') ?? 20), 100),
      ),
    )
  }),

  // ── 대사 (API-RCN-001~003) ──
  http.get('/api/reconciliations/card-bills', async ({ request }) => {
    await delay(250)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('FINANCE')) return forbidden()
    const q = new URL(request.url).searchParams
    const runNo = q.get('runNo') ? Number(q.get('runNo')) : undefined
    const result = cardBillRecon(String(q.get('month')), runNo)
    if (!result) return error(404, 'RECON_RESULT_NOT_FOUND', '대사 결과가 없습니다.')
    return HttpResponse.json(result)
  }),

  http.post('/api/reconciliations/bank-transfers', async ({ request }) => {
    await delay(600)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('FINANCE')) return forbidden()
    const date = new URL(request.url).searchParams.get('date')
    if (!date) return error(400, 'INVALID_REQUEST', '입력값을 확인해 주세요.', [{ field: 'date', message: '필수입니다.' }])
    return HttpResponse.json(runBankRecon(date))
  }),

  http.get('/api/reconciliations/bank-transfers', async ({ request }) => {
    await delay(200)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('FINANCE')) return forbidden()
    const q = new URL(request.url).searchParams
    const runNo = q.get('runNo') ? Number(q.get('runNo')) : undefined
    const result = bankRecon(String(q.get('date')), runNo)
    if (!result) return error(404, 'RECON_RESULT_NOT_FOUND', '대사 결과가 없습니다.')
    return HttpResponse.json(result)
  }),

  // ── 모의 서버 모드 (IF-SIM-001). 제어판이 바꾸고 가짜 마감·대사가 본다 ──
  // IF-SIM-005 모의 ERP 수신 전표(같은 전표번호 요청 수). /sim/:server/mode보다 먼저 둘 필요는 없지만 ERP 전용
  http.get('/sim/erp/journals', async ({ request }) => {
    await delay(150)
    return HttpResponse.json({ items: receivedJournals(new URL(request.url).searchParams.get('entryNo')) })
  }),

  http.get('/sim/:server/mode', ({ params }) => {
    const server = String(params.server) as keyof typeof simModes
    const state = simModes[server]
    if (!state) return HttpResponse.json({ code: 'NOT_FOUND', message: '없는 모의 서버입니다.' }, { status: 404 })
    return HttpResponse.json({ server: server.toUpperCase(), ...state })
  }),

  http.post('/sim/:server/mode', async ({ request, params }) => {
    const server = String(params.server) as keyof typeof simModes
    if (!simModes[server]) return HttpResponse.json({ code: 'NOT_FOUND', message: '없는 모의 서버입니다.' }, { status: 404 })
    const body = (await request.json()) as Partial<(typeof simModes)['card']>
    simModes[server] = { ...body, mode: body.mode ?? 'NORMAL', delayMillis: body.delayMillis ?? null, changedAt: now() }
    return HttpResponse.json({ server: server.toUpperCase(), ...simModes[server] })
  }),

  // ── 카드 대금 이체 (API-PAY-001~005). /api/transfers/preview를 /:transferNo보다 먼저 ──
  http.get('/api/transfers/preview', async ({ request }) => {
    await delay(250)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('FINANCE')) return forbidden()
    const month = String(new URL(request.url).searchParams.get('month'))
    const preview = transferPreview(month)
    if (!preview) return error(409, 'CLOSING_NOT_CONFIRMED', '마감이 확정된 월만 이체할 수 있습니다.')
    return HttpResponse.json(preview)
  }),

  http.post('/api/transfers', async ({ request }) => {
    await delay(400)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('FINANCE')) return forbidden()
    const bodyText = await request.text()
    return withIdempotency(request, user, '/api/transfers', bodyText, () => {
      const { billingMonth } = JSON.parse(bodyText) as { billingMonth?: string }
      if (!billingMonth) {
        return error(400, 'INVALID_REQUEST', '입력값을 확인해 주세요.', [{ field: 'billingMonth', message: '필수입니다.' }])
      }
      const result = executeTransfers(billingMonth, user.loginId)
      if (!result.ok) return error(result.status, result.code, result.message)
      // V9: 등록만 하고 은행에는 보내지 않으므로 201(DEC-45)
      return HttpResponse.json({ billingMonth, transfers: result.transfers }, { status: 201 })
    })
  }),

  http.post('/api/transfers/:transferNo/approve', async ({ request, params }) => {
    await delay(500)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('FINANCE')) return forbidden()
    const no = String(params.transferNo)
    return withIdempotency(request, user, `/api/transfers/${no}/approve`, '', () => {
      const result = approveTransfer(no, user.loginId)
      if (!result.ok) return error(result.status, result.code, result.message)
      return HttpResponse.json(result.transfer, { status: 202 })
    })
  }),

  http.get('/api/transfers', async ({ request }) => {
    await delay(150)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('FINANCE')) return forbidden()
    return HttpResponse.json(transferList(String(new URL(request.url).searchParams.get('month')), user.loginId))
  }),

  http.get('/api/transfers/:transferNo', async ({ request, params }) => {
    await delay(150)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('FINANCE')) return forbidden()
    const detail = transferDetail(String(params.transferNo), user.loginId)
    if (!detail) return error(404, 'TRANSFER_NOT_FOUND', '이체를 찾을 수 없습니다.')
    return HttpResponse.json(detail)
  }),

  http.post('/api/transfers/:transferNo/inquiry', async ({ request, params }) => {
    await delay(700)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('FINANCE')) return forbidden()
    const result = manualInquiry(String(params.transferNo), user.loginId)
    if (!result.ok) return error(result.status, result.code, result.message)
    return HttpResponse.json(result.transfer)
  }),

  // ── 모의 카드사 시연용 (IF-SIM-002~004) ──
  http.get('/sim/card/cards', async () => {
    await delay(150)
    return HttpResponse.json({ items: SIM_CARDS.map(({ ownerId: _o, ...c }) => c) })
  }),

  http.get('/sim/card/transactions', async ({ request }) => {
    await delay(150)
    const q = new URL(request.url).searchParams
    return HttpResponse.json({ items: recentApprovals(q.get('cardRefNo'), Math.min(Number(q.get('limit') ?? 20), 100)) })
  }),

  http.post('/sim/card/transactions', async ({ request }) => {
    await delay(250)
    const result = createSimTransaction((await request.json()) as Parameters<typeof createSimTransaction>[0])
    if (!result.ok) return HttpResponse.json({ code: result.code, message: result.message }, { status: result.status })
    return HttpResponse.json({ item: result.item })
  }),

  // API-CARD-002 카드 내역 즉시 수신 (관리자)
  http.post('/api/admin/card-transactions/collect', async ({ request }) => {
    await delay(500)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('ADMIN')) return forbidden()
    return HttpResponse.json(collectFromCardCompany(simModes.card.mode === 'DUPLICATE'))
  }),

  // ── 전표 (API-LED-001·002) ──
  http.get('/api/journal-entries', async ({ request }) => {
    await delay(250)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('FINANCE')) return forbidden()
    const q = new URL(request.url).searchParams
    const month = String(q.get('month'))
    const entryType = q.get('entryType')
    const page = Number(q.get('page') ?? 1)
    const size = Math.min(Number(q.get('size') ?? 20), 100)
    const list = journalsFor(month).filter((j) => !entryType || j.entryType === entryType)
    const items = list.slice((page - 1) * size, page * size).map(({ lines: _l, reversalCardTransactionId: _r, ...rest }) => rest)
    return HttpResponse.json({ page, size, totalCount: list.length, items })
  }),

  http.get('/api/journal-entries/:id', async ({ request, params }) => {
    await delay(200)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('FINANCE')) return forbidden()
    const j = journalById(Number(params.id))
    if (!j) return error(404, 'JOURNAL_ENTRY_NOT_FOUND', '전표를 찾을 수 없습니다.')
    return HttpResponse.json(j)
  }),

  // ── 사용자·조직도 (API-ADM-001~003) ──
  http.get('/api/admin/members', async ({ request }) => {
    await delay(250)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('ADMIN')) return forbidden()
    const q = new URL(request.url).searchParams
    const dept = q.get('departmentCode')
    const page = Number(q.get('page') ?? 1)
    const size = Math.min(Number(q.get('size') ?? 20), 100)
    const list = ADMIN_MEMBERS.filter((m) => !dept || m.departmentCode === dept)
      .sort((a, b) => a.departmentCode.localeCompare(b.departmentCode) || a.memberId - b.memberId)
      .map((m) => ({
        memberId: m.memberId,
        loginId: m.loginId,
        name: m.name,
        departmentCode: m.departmentCode,
        position: m.position,
        roles: memberRoles(m),
        manager: DEPARTMENTS.some((d) => d.managerId === m.memberId),
        locked: !!loginState(m.memberId).lockedAt,
        loginFailCount: loginState(m.memberId).failCount,
      }))
    return HttpResponse.json({ page, size, totalCount: list.length, items: list.slice((page - 1) * size, page * size) })
  }),

  http.put('/api/admin/members/:memberId/roles', async ({ request, params }) => {
    await delay(300)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('ADMIN')) return forbidden()
    const memberId = Number(params.memberId)
    if (memberId === user.id) return error(403, 'SELF_ROLE_CHANGE_NOT_ALLOWED', '본인 권한은 변경할 수 없습니다.')
    const target = ADMIN_MEMBERS.find((m) => m.memberId === memberId)
    if (!target) return error(404, 'NOT_FOUND', '요청한 정보를 찾을 수 없습니다.')
    const { roles = [] } = (await request.json()) as { roles?: string[] }
    const allowed = ['EMPLOYEE', 'FINANCE', 'ADMIN']
    if (roles.includes('APPROVER')) {
      return error(400, 'INVALID_REQUEST', '입력값을 확인해 주세요.', [
        { field: 'roles', message: '결재자는 부서장 지정으로 정해집니다.' },
      ])
    }
    if (roles.some((r) => !allowed.includes(r)) || !roles.includes('EMPLOYEE')) {
      return error(400, 'INVALID_REQUEST', '입력값을 확인해 주세요.', [
        { field: 'roles', message: 'EMPLOYEE를 포함한 EMPLOYEE·FINANCE·ADMIN 중에서 골라 주세요.' },
      ])
    }
    const before = target.storedRoles.join(',')
    target.storedRoles = [...new Set(roles)] as typeof target.storedRoles
    addAudit({
      eventType: 'ROLE_CHANGE',
      targetMemberId: target.memberId,
      targetLoginId: target.loginId,
      targetName: target.name,
      departmentCode: null,
      beforeValue: before,
      afterValue: target.storedRoles.join(','),
      actorLoginId: user.loginId,
    })
    return HttpResponse.json({ memberId, roles: memberRoles(target) })
  }),

  http.put('/api/admin/departments/:departmentCode/manager', async ({ request, params }) => {
    await delay(300)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('ADMIN')) return forbidden()
    const dept = DEPARTMENTS.find((d) => d.departmentCode === params.departmentCode)
    if (!dept) return error(404, 'NOT_FOUND', '요청한 정보를 찾을 수 없습니다.')
    const { memberId } = (await request.json()) as { memberId?: number }
    const member = ADMIN_MEMBERS.find((m) => m.memberId === memberId)
    if (!member || member.departmentCode !== dept.departmentCode) {
      return error(400, 'INVALID_REQUEST', '입력값을 확인해 주세요.', [
        { field: 'memberId', message: '그 부서 소속 사용자만 부서장으로 지정할 수 있습니다.' },
      ])
    }
    const before = dept.managerId
    dept.managerId = member.memberId
    addAudit({
      eventType: 'MANAGER_CHANGE',
      targetMemberId: member.memberId,
      targetLoginId: member.loginId,
      targetName: member.name,
      departmentCode: dept.departmentCode,
      beforeValue: before === null ? null : String(before),
      afterValue: String(member.memberId),
      actorLoginId: user.loginId,
    })
    return HttpResponse.json({ departmentCode: dept.departmentCode, managerMemberId: member.memberId })
  }),

  // ── 부서 예산 (API-BUD-001·002) ──
  http.get('/api/budgets', async ({ request }) => {
    await delay(200)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('FINANCE')) return forbidden()
    const month = new URL(request.url).searchParams.get('month') ?? ''
    if (!/^\d{4}-(0[1-9]|1[0-2])$/.test(month)) {
      return error(400, 'INVALID_REQUEST', '입력값을 확인해 주세요.', [{ field: 'month', message: 'YYYY-MM 형식으로 입력해 주세요.' }])
    }
    const items = budgets
      .filter((b) => b.month === month)
      .sort((a, b) => a.departmentCode.localeCompare(b.departmentCode))
      .map((b) => ({
        departmentCode: b.departmentCode,
        departmentName: departmentName(b.departmentCode),
        budgetAmount: b.budgetAmount,
        usedAmount: b.usedAmount,
        balanceAmount: b.balanceAmount,
      }))
    return HttpResponse.json({ items })
  }),

  http.post('/api/budget-transfers', async ({ request }) => {
    await delay(400)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('FINANCE')) return forbidden()
    const bodyText = await request.text()
    return withIdempotency(request, user, '/api/budget-transfers', bodyText, () => {
      const result = transferBudget(JSON.parse(bodyText || '{}'), user.loginId)
      if (result.ok) {
        const { ok: _ok, ...body } = result
        return HttpResponse.json(body, { status: 201 })
      }
      if ('field' in result) return error(400, 'INVALID_REQUEST', '입력값을 확인해 주세요.', [{ field: result.field, message: result.message }])
      return error(result.status, result.code, result.message)
    })
  }),

  // ── ERP 전송 현황 (API-ERP-001) ──
  http.get('/api/erp-outbox', async ({ request }) => {
    await delay(200)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('FINANCE')) return forbidden()
    const q = new URL(request.url).searchParams
    const status = q.get('status')
    if (status && !['PENDING', 'SENT', 'RETRY_WAIT'].includes(status)) {
      return error(400, 'INVALID_REQUEST', '입력값을 확인해 주세요.', [{ field: 'status', message: '알 수 없는 전송 상태입니다.' }])
    }
    const page = Number(q.get('page') ?? 1)
    const size = Number(q.get('size') ?? 20)
    if (page < 1 || size < 1 || size > 100) {
      return error(400, 'INVALID_REQUEST', '입력값을 확인해 주세요.', [{ field: page < 1 ? 'page' : 'size', message: '범위를 벗어났습니다.' }])
    }
    const list = outboxList(status)
    return HttpResponse.json({ page, size, totalCount: list.length, items: list.slice((page - 1) * size, page * size) })
  }),

  // API-ADM-004 잠금 해제(DEC-47). 멱등키 없음: 두 번째는 409 ACCOUNT_NOT_LOCKED
  http.put('/api/admin/members/:memberId/unlock', async ({ request, params }) => {
    await delay(300)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('ADMIN')) return forbidden()
    const target = ADMIN_MEMBERS.find((m) => m.memberId === Number(params.memberId))
    if (!target) return error(404, 'NOT_FOUND', '요청한 정보를 찾을 수 없습니다.')
    const state = loginState(target.memberId)
    if (!state.lockedAt) return error(409, 'ACCOUNT_NOT_LOCKED', '잠긴 계정이 아닙니다.')
    state.lockedAt = null
    state.failCount = 0
    addAudit({
      eventType: 'ACCOUNT_UNLOCK',
      targetMemberId: target.memberId,
      targetLoginId: target.loginId,
      targetName: target.name,
      departmentCode: null,
      beforeValue: 'LOCKED',
      afterValue: 'UNLOCKED',
      actorLoginId: user.loginId,
    })
    return HttpResponse.json({ memberId: target.memberId, locked: false, loginFailCount: 0 })
  }),

  // API-ADM-005 사용자 감사 이력(최근 순)
  http.get('/api/admin/member-audit-histories', async ({ request }) => {
    await delay(200)
    const user = currentUser(request)
    if (!user) return unauthorized()
    if (!user.roles.includes('ADMIN')) return forbidden()
    const q = new URL(request.url).searchParams
    const eventType = q.get('eventType')
    if (eventType && !['ROLE_CHANGE', 'MANAGER_CHANGE', 'ACCOUNT_LOCK', 'ACCOUNT_UNLOCK'].includes(eventType)) {
      return error(400, 'INVALID_REQUEST', '입력값을 확인해 주세요.', [{ field: 'eventType', message: '알 수 없는 이력 구분입니다.' }])
    }
    const memberId = q.get('memberId') ? Number(q.get('memberId')) : null
    const page = Number(q.get('page') ?? 1)
    const size = Number(q.get('size') ?? 20)
    if (page < 1 || size < 1 || size > 100) {
      return error(400, 'INVALID_REQUEST', '입력값을 확인해 주세요.', [{ field: page < 1 ? 'page' : 'size', message: '범위를 벗어났습니다.' }])
    }
    const list = auditHistories
      .filter((h) => (!eventType || h.eventType === eventType) && (memberId === null || h.targetMemberId === memberId))
      .sort((a, b) => b.occurredAt.localeCompare(a.occurredAt) || b.auditHistoryId - a.auditHistoryId)
    return HttpResponse.json({ page, size, totalCount: list.length, items: list.slice((page - 1) * size, page * size) })
  }),
]
