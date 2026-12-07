import dayjs from 'dayjs'
import 'dayjs/locale/ko'

dayjs.locale('ko')

/** 33000 → "33,000원". 금액은 정수(원)로만 온다. */
export function formatWon(amount: number | null | undefined): string {
  if (amount === null || amount === undefined) return '-'
  return `${amount.toLocaleString('ko-KR')}원`
}

/** 부호를 붙여 보여 준다. 대사 차이 금액 등. */
export function formatSignedWon(amount: number | null | undefined): string {
  if (amount === null || amount === undefined) return '-'
  const sign = amount > 0 ? '+' : ''
  return `${sign}${formatWon(amount)}`
}

/** ISO 일시 → "2026-12-01 13:05" */
export function formatDateTime(value: string | null | undefined): string {
  if (!value) return '-'
  return dayjs(value).format('YYYY-MM-DD HH:mm')
}

/** ISO 일시 → "2026-12-01 13:05:34" (이체 이력처럼 초가 필요한 곳) */
export function formatDateTimeSec(value: string | null | undefined): string {
  if (!value) return '-'
  return dayjs(value).format('YYYY-MM-DD HH:mm:ss')
}

export function formatDate(value: string | null | undefined): string {
  if (!value) return '-'
  return dayjs(value).format('YYYY-MM-DD')
}

/** "2026-11" → "2026년 11월" */
export function formatMonth(value: string | null | undefined): string {
  if (!value) return '-'
  return dayjs(`${value}-01`).format('YYYY년 M월')
}

/** 서버로 보내는 월 형식 "YYYY-MM" */
export function toYearMonth(value: dayjs.Dayjs): string {
  return value.format('YYYY-MM')
}

/** 지난달 "YYYY-MM" (홈의 마감 대상월과 같은 기준, 화면 기본값용) */
export function previousMonth(): string {
  return dayjs().subtract(1, 'month').format('YYYY-MM')
}
