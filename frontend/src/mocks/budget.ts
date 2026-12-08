import dayjs from 'dayjs'
import { cardTransactions, DEPARTMENTS, type MockClaim } from './db'

// 가짜 부서 예산(DEC-41·43·46).
// - 예산액은 처음 배정액이라 바뀌지 않고, 잔액은 승인(−)·반대 분개(+)·예산 이동(±)으로 바뀐다.
// - 불변식: 예산액 + 받은 이동 − 보낸 이동 = 잔액 + 사용액
// 시연용으로 이번 달 영업1팀(D110)은 거의 다 써서 잔액이 20만 원뿐이다.
// 그래서 박팀장 결재함의 고액 결의(결의 11, 35만 2천 원)는 예산 부족으로 승인되지 않고,
// 재무팀이 다른 부서 예산을 옮겨 준 뒤에 승인된다(기획서 11장 시연).

export interface MockBudget {
  month: string
  departmentCode: string
  budgetAmount: number
  usedAmount: number
  balanceAmount: number
}

export interface MockBudgetTransfer {
  budgetTransferId: number
  month: string
  fromDepartmentCode: string
  toDepartmentCode: string
  amount: number
  createdAt: string
  createdBy: string
}

/** 테이블 정의서 공유 기준 데이터의 금액. 가짜 부서 코드에 맞춰 재무팀은 D300 */
const INITIAL: Record<string, number> = {
  D100: 3_000_000,
  D110: 5_000_000,
  D120: 5_000_000,
  D300: 3_000_000,
  // D900(경영지원팀)은 예산 행이 없다 → 승인 409 BUDGET_NOT_ALLOCATED 확인용
}

export const budgets: MockBudget[] = []
export const budgetTransfers: MockBudgetTransfer[] = []
let nextBudgetTransferId = 1

function seed() {
  const thisMonth = dayjs().format('YYYY-MM')
  const lastMonth = dayjs().subtract(1, 'month').format('YYYY-MM')
  for (const month of [lastMonth, thisMonth]) {
    for (const [departmentCode, amount] of Object.entries(INITIAL)) {
      // 이번 달 영업1팀은 이미 480만 원을 써서 잔액 20만 원
      const used = month === thisMonth && departmentCode === 'D110' ? 4_800_000 : month === lastMonth ? Math.round(amount * 0.62) : 0
      budgets.push({ month, departmentCode, budgetAmount: amount, usedAmount: used, balanceAmount: amount - used })
    }
  }
}
seed()

export function departmentName(code: string) {
  return DEPARTMENTS.find((d) => d.departmentCode === code)?.departmentName ?? code
}

export function findBudget(month: string, departmentCode: string) {
  return budgets.find((b) => b.month === month && b.departmentCode === departmentCode)
}

type Fail = { ok: false; status: number; code: string; message: string }

/**
 * 결의 승인 때 예산 차감(DEC-46). 부서별 사용액 = 공급가 합계를 배부 비율로 나눈 금액,
 * 원 미만 절사, 끝전은 비율이 가장 큰 부서. 예산월 = 전표 귀속월(카드 거래월).
 * 하나라도 실패하면 아무것도 바꾸지 않는다(승인 전체 롤백과 같은 결과).
 */
export function chargeBudgetForClaim(claim: MockClaim): { ok: true } | Fail {
  const supply = claim.items.reduce((sum, item) => {
    const tx = cardTransactions.find((t) => t.cardTransactionId === item.cardTransactionId)
    return sum + (tx?.supplyAmount ?? item.totalAmount - Math.floor(item.totalAmount / 11))
  }, 0)
  const month = dayjs(claim.items[0]?.transactedAt).format('YYYY-MM')
  const allocations = [...claim.allocations].sort((a, b) => a.departmentCode.localeCompare(b.departmentCode))
  const shares = allocations.map((a) => ({ departmentCode: a.departmentCode, rate: a.rate, amount: Math.floor((supply * a.rate) / 100) }))
  const remainder = supply - shares.reduce((s, x) => s + x.amount, 0)
  if (remainder > 0 && shares.length) {
    const top = shares.reduce((best, x) => (x.rate > best.rate ? x : best), shares[0])
    top.amount += remainder
  }
  // 부서 코드 오름차순으로 '잠그고' 검사
  for (const share of shares) {
    const row = findBudget(month, share.departmentCode)
    if (!row) {
      return { ok: false, status: 409, code: 'BUDGET_NOT_ALLOCATED', message: '해당 월 부서 예산이 배정되지 않았습니다. 재무팀에 문의해 주세요.' }
    }
    if (row.balanceAmount < share.amount) {
      return {
        ok: false,
        status: 409,
        code: 'BUDGET_INSUFFICIENT',
        message: '부서 예산 잔액이 부족합니다. 예산 이동 후 다시 승인해 주세요.',
      }
    }
  }
  for (const share of shares) {
    const row = findBudget(month, share.departmentCode)!
    row.balanceAmount -= share.amount
    row.usedAmount += share.amount
  }
  return { ok: true }
}

/** API-BUD-002 부서 간 예산 이동. 예산액은 그대로, 잔액만 옮긴다(DEC-43) */
export function transferBudget(
  body: { month?: string; fromDepartmentCode?: string; toDepartmentCode?: string; amount?: number },
  loginId: string,
): { ok: true; budgetTransferId: number; fromBalanceAmount: number; toBalanceAmount: number } | Fail | { ok: false; status: 400; field: string; message: string } {
  const { month, fromDepartmentCode, toDepartmentCode, amount } = body
  if (!month || !/^\d{4}-(0[1-9]|1[0-2])$/.test(month)) return { ok: false, status: 400, field: 'month', message: 'YYYY-MM 형식으로 입력해 주세요.' }
  if (!fromDepartmentCode) return { ok: false, status: 400, field: 'fromDepartmentCode', message: '보내는 부서를 골라 주세요.' }
  if (!toDepartmentCode) return { ok: false, status: 400, field: 'toDepartmentCode', message: '받는 부서를 골라 주세요.' }
  if (fromDepartmentCode === toDepartmentCode) return { ok: false, status: 400, field: 'toDepartmentCode', message: '보내는 부서와 다른 부서를 골라 주세요.' }
  if (!amount || amount <= 0 || !Number.isInteger(amount)) return { ok: false, status: 400, field: 'amount', message: '0보다 큰 원 단위 금액을 입력해 주세요.' }
  const from = findBudget(month, fromDepartmentCode)
  const to = findBudget(month, toDepartmentCode)
  if (!from || !to) return { ok: false, status: 404, code: 'BUDGET_NOT_FOUND', message: '부서 예산을 찾을 수 없습니다.' }
  if (from.balanceAmount < amount) return { ok: false, status: 409, code: 'BUDGET_INSUFFICIENT', message: '예산 잔액이 부족합니다.' }
  from.balanceAmount -= amount
  to.balanceAmount += amount
  const id = nextBudgetTransferId++
  budgetTransfers.push({
    budgetTransferId: id,
    month,
    fromDepartmentCode,
    toDepartmentCode,
    amount,
    createdAt: dayjs().format('YYYY-MM-DDTHH:mm:ssZ'),
    createdBy: loginId,
  })
  return { ok: true, budgetTransferId: id, fromBalanceAmount: from.balanceAmount, toBalanceAmount: to.balanceAmount }
}
