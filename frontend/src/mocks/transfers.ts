import dayjs from 'dayjs'
import type { ReconItem, ReconResult, Transfer } from '../api/types'
import { simModes } from './sim'

// 가짜 카드 대금 이체 기록과 은행 이체 대사.
// 두 달 전 청구분은 지난달 8일에 이체를 마친 것으로 둔다(이체 대사 확인용).
// 이체 실행 화면을 만들 때 이 파일에 실행·재조회를 더한다.

export const CARD_COMPANIES = [
  { code: 'C01', name: '모의카드사 A', bankCode: '999', accountNo: '110-200-300001', holder: '모의카드사A' },
  { code: 'C02', name: '모의카드사 B', bankCode: '999', accountNo: '110-200-300002', holder: '모의카드사B' },
]

export const transfers: Transfer[] = []

function seedDoneTransfers() {
  const billingMonth = dayjs().subtract(2, 'month').format('YYYY-MM')
  const day = dayjs().subtract(1, 'month').date(8).hour(10).minute(0).second(0)
  const amounts = [4_380_000, 1_012_500]
  CARD_COMPANIES.forEach((c, i) => {
    transfers.push({
      transferNo: `PT${day.format('YYYYMMDD')}${String(i + 1).padStart(6, '0')}`,
      cardCompanyCode: c.code,
      cardCompanyName: c.name,
      billingMonth,
      amount: amounts[i],
      depositBankCode: c.bankCode,
      depositAccountNo: c.accountNo,
      status: 'DONE',
      inquiryCount: 0,
      lastInquiryAt: null,
      nextInquiryAt: null,
      requestedAt: day.format('YYYY-MM-DDTHH:mm:ssZ'),
      completedAt: day.add(2, 'second').format('YYYY-MM-DDTHH:mm:ssZ'),
      bankResultCode: '0000',
      bankResultMessage: '정상 처리',
    })
  })
}
seedDoneTransfers()

/** 기본 이체 대사 날짜: 가장 최근 이체일 */
export function latestTransferDate(): string | null {
  const dates = transfers.map((t) => t.requestedAt?.slice(0, 10)).filter(Boolean) as string[]
  return dates.sort().at(-1) ?? null
}

const bankRecons = new Map<string, ReconResult[]>()

export function runBankRecon(date: string): ReconResult {
  const ours = transfers.filter((t) => t.requestedAt?.slice(0, 10) === date)
  const bank = simModes.bank
  const items: ReconItem[] = ours.map((t, i) => {
    const diffTarget = bank.mode === 'BANK_RECORD_DIFF' && (bank.transferNo ? bank.transferNo === t.transferNo : i === 0)
    const actualAmount = diffTarget ? t.amount + 1 : t.amount
    // 우리 기록이 처리 중·수동 확인이어도 은행은 이미 처리했을 수 있다(무응답 모드)
    const actualStatus = t.status === 'FAILED' ? 'FAILED' : 'DONE'
    const amountOk = actualAmount === t.amount
    const statusOk = actualStatus === t.status
    return {
      level: 'DETAIL',
      cardCompanyCode: t.cardCompanyCode,
      cardCompanyName: t.cardCompanyName,
      approvalNo: null,
      transactionType: null,
      transferNo: t.transferNo,
      expectedAmount: t.amount,
      actualAmount,
      differenceAmount: actualAmount - t.amount,
      expectedCount: null,
      actualCount: null,
      expectedStatus: t.status,
      actualStatus,
      matched: amountOk && statusOk,
      mismatchReason: !amountOk ? 'AMOUNT_DIFF' : !statusOk ? 'STATUS_DIFF' : null,
    }
  })
  const list = bankRecons.get(date) ?? []
  const result: ReconResult = {
    reconType: 'BANK_TRANSFER',
    baseKey: date,
    runNo: list.length + 1,
    reconciledAt: dayjs().format('YYYY-MM-DDTHH:mm:ssZ'),
    matchCount: items.filter((i) => i.matched).length,
    mismatchCount: items.filter((i) => !i.matched).length,
    items,
  }
  list.push(result)
  bankRecons.set(date, list)
  return result
}

export function bankRecon(date: string, runNo?: number): ReconResult | null {
  const list = bankRecons.get(date) ?? []
  return (runNo ? list.find((r) => r.runNo === runNo) : list.at(-1)) ?? null
}

export function bankReconMismatchTotal() {
  return [...bankRecons.values()].reduce((s, list) => s + (list.at(-1)?.mismatchCount ?? 0), 0)
}
