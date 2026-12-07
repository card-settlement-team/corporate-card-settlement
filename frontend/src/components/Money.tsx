import type { CSSProperties } from 'react'
import { colors } from '../app/theme'

interface Props {
  value: number | null | undefined
  /** 차이 금액처럼 +/− 부호를 붙일 때 */
  signed?: boolean
  /** 0이 아닐 때 빨간색(대사 차이 등) */
  highlightNonZero?: boolean
  strong?: boolean
  style?: CSSProperties
}

/** 금액은 천 단위 쉼표 + "원", 자릿수 정렬(기획서 6장 화면 원칙) */
export function Money({ value, signed, highlightNonZero, strong, style }: Props) {
  if (value === null || value === undefined) return <span>-</span>
  const sign = signed && value > 0 ? '+' : ''
  const color = highlightNonZero && value !== 0 ? colors.danger : undefined
  return (
    <span className="num" style={{ color, fontWeight: strong ? 600 : undefined, whiteSpace: 'nowrap', ...style }}>
      {sign}
      {value.toLocaleString('ko-KR')}원
    </span>
  )
}
