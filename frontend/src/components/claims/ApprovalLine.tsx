import { CheckCircleFilled, ClockCircleOutlined, CloseCircleFilled, RightOutlined } from '@ant-design/icons'
import { Flex } from 'antd'
import { Fragment } from 'react'
import { colors } from '../../app/theme'
import { formatDateTime } from '../../lib/format'

export type LineState = 'done' | 'current' | 'wait' | 'rejected'

export interface LineStep {
  /** 기안, 결재 */
  role: string
  name: string
  position?: string
  state: LineState
  at?: string | null
}

const STATE_STYLE: Record<LineState, { color: string; bg: string; icon: React.ReactNode; text: string }> = {
  done: { color: colors.success, bg: colors.successSoft, icon: <CheckCircleFilled />, text: '완료' },
  current: { color: colors.primary, bg: colors.primarySoft, icon: <ClockCircleOutlined />, text: '대기' },
  wait: { color: colors.muted, bg: '#f3f4f6', icon: <ClockCircleOutlined />, text: '예정' },
  rejected: { color: colors.danger, bg: colors.dangerSoft, icon: <CloseCircleFilled />, text: '반려' },
}

/**
 * 결재선: 기안 → 결재. 국내 전자결재 서식의 결재란처럼 단계마다 사람과 상태를 보여 준다.
 * 이 프로젝트는 부서장 1단계 결재(기획서 13장)라 두 칸이다.
 */
export function ApprovalLine({ steps }: { steps: LineStep[] }) {
  return (
    <Flex align="stretch" gap={6}>
      {steps.map((step, i) => {
        const s = STATE_STYLE[step.state]
        return (
          <Fragment key={`${step.role}-${i}`}>
            {i > 0 && (
              <Flex align="center" style={{ color: colors.muted, fontSize: 10 }}>
                <RightOutlined />
              </Flex>
            )}
            <div
              style={{
                flex: 1,
                minWidth: 0,
                border: `1px solid ${colors.border}`,
                borderRadius: 10,
                padding: '8px 10px',
                background: '#fff',
              }}
            >
              <Flex justify="space-between" align="center" style={{ fontSize: 11, color: colors.muted }}>
                <span>{step.role}</span>
                <span style={{ color: s.color, background: s.bg, borderRadius: 6, padding: '0 6px' }}>
                  {s.icon} {s.text}
                </span>
              </Flex>
              <div style={{ fontWeight: 600, marginTop: 4, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
                {step.name}
                {step.position && (
                  <span style={{ fontWeight: 400, fontSize: 12, color: colors.muted, marginLeft: 4 }}>{step.position}</span>
                )}
              </div>
              {step.at && <div style={{ fontSize: 11, color: colors.muted }}>{formatDateTime(step.at)}</div>}
            </div>
          </Fragment>
        )
      })}
    </Flex>
  )
}
