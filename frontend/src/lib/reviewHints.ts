import dayjs from 'dayjs'
import type { ClaimDetail } from '../api/types'

/** 결재자가 한 번 더 볼 내역(실제 서비스의 '정책 위반·확인 필요' 표시를 흉내 낸 화면 안내) */
export function reviewHints(claim: ClaimDetail): string[] {
  const hints: string[] = []
  for (const item of claim.items) {
    const t = dayjs(item.transactedAt)
    const day = t.day()
    if (day === 0 || day === 6) hints.push(`${item.merchantName}: 주말(${t.format('M/D ddd')}) 사용`)
    if (t.hour() >= 22 || t.hour() < 6) hints.push(`${item.merchantName}: 심야(${t.format('HH:mm')}) 사용`)
    if (item.totalAmount >= 300_000) hints.push(`${item.merchantName}: 30만 원 이상 고액 사용`)
  }
  return hints
}
