import { Tag } from 'antd'
import type { CodeInfo } from '../lib/codes'

interface Props<K extends string> {
  /** codes.ts의 표 (CLAIM_STATUS, TRANSFER_STATUS 등) */
  codes: Record<K, CodeInfo>
  value: K | null | undefined
}

/** 상태를 색과 글자로 함께 보여 준다. 모르는 코드는 코드 그대로. */
export function StatusTag<K extends string>({ codes, value }: Props<K>) {
  if (!value) return <span>-</span>
  const info = codes[value]
  if (!info) return <Tag>{value}</Tag>
  return <Tag color={info.color}>{info.label}</Tag>
}
