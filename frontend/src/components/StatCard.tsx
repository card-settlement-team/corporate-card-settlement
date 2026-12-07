import { Card, Flex, Typography } from 'antd'
import type { ReactNode } from 'react'
import { colors, toneColors, type Tone } from '../app/theme'

interface Props {
  label: string
  value: ReactNode
  unit?: string
  icon: ReactNode
  tone?: Tone
  /** 값 아래 작은 설명 */
  hint?: ReactNode
  onClick?: () => void
}

/** 홈·재무 화면의 요약 숫자 카드 */
export function StatCard({ label, value, unit, icon, tone = 'primary', hint, onClick }: Props) {
  const t = toneColors(tone)
  return (
    <Card
      className={`surface-card${onClick ? ' clickable' : ''}`}
      onClick={onClick}
      styles={{ body: { padding: 20 } }}
      style={{ height: '100%' }}
    >
      <Flex justify="space-between" align="flex-start" gap={12}>
        <div style={{ minWidth: 0 }}>
          <Typography.Text type="secondary" style={{ fontSize: 13 }}>
            {label}
          </Typography.Text>
          <div className="num" style={{ fontSize: 28, fontWeight: 700, lineHeight: 1.25, marginTop: 6, color: colors.ink, whiteSpace: 'nowrap' }}>
            {value}
            {unit && (
              <span style={{ fontSize: 15, fontWeight: 500, color: colors.muted, marginLeft: 4 }}>{unit}</span>
            )}
          </div>
          {hint && <div style={{ marginTop: 6, fontSize: 12, color: colors.muted }}>{hint}</div>}
        </div>
        <div
          style={{
            width: 44,
            height: 44,
            borderRadius: 12,
            background: t.bg,
            color: t.fg,
            display: 'grid',
            placeItems: 'center',
            fontSize: 20,
            flexShrink: 0,
          }}
        >
          {icon}
        </div>
      </Flex>
    </Card>
  )
}
