import { WarningFilled } from '@ant-design/icons'
import { Alert, Flex, Table, Timeline, Typography } from 'antd'
import type { ReactNode } from 'react'
import type { ClaimDetail, ClaimItem } from '../../api/types'
import { colors } from '../../app/theme'
import { APPROVAL_ACTION } from '../../lib/codes'
import { formatDateTime } from '../../lib/format'
import { reviewHints } from '../../lib/reviewHints'
import { Money } from '../Money'
import { ApprovalLine, type LineStep } from './ApprovalLine'

// 결의 한 건의 내용(결재선, 확인할 점, 사용 내역, 부서 배부, 결재 이력).
// 결재함 상세와 내 결의 현황 상세에서 같이 쓴다.

function lineSteps(claim: ClaimDetail): LineStep[] {
  const submit = [...claim.history].reverse().find((h) => h.actionType === 'SUBMIT')
  const decision = [...claim.history].reverse().find((h) => h.actionType !== 'SUBMIT')
  const decided = decision && (!submit || decision.actedAt >= submit.actedAt) ? decision : undefined
  const approverState: LineStep['state'] =
    claim.claimStatus === 'APPROVED'
      ? 'done'
      : claim.claimStatus === 'REJECTED'
        ? 'rejected'
        : claim.claimStatus === 'SUBMITTED'
          ? 'current'
          : 'wait'
  return [
    {
      role: '기안',
      name: claim.writer.name,
      state: submit && claim.claimStatus !== 'DRAFT' ? 'done' : 'current',
      at: claim.claimStatus !== 'DRAFT' ? submit?.actedAt : null,
    },
    {
      role: '결재',
      name: claim.approver?.name ?? '상신 때 지정',
      state: approverState,
      at: decided?.actedAt ?? null,
    },
  ]
}

function Section({ title, extra, children }: { title: string; extra?: ReactNode; children: ReactNode }) {
  return (
    <div style={{ marginTop: 24 }}>
      <Flex justify="space-between" align="center" style={{ marginBottom: 10 }}>
        <Typography.Text strong>{title}</Typography.Text>
        {extra}
      </Flex>
      {children}
    </div>
  )
}

export function ClaimDetailView({ claim, showHints = false }: { claim: ClaimDetail; showHints?: boolean }) {
  const hints = showHints ? reviewHints(claim) : []

  return (
    <>
      <ApprovalLine steps={lineSteps(claim)} />

      {claim.claimStatus === 'REJECTED' && claim.lastRejectReason && (
        <Alert
          type="error"
          showIcon
          style={{ marginTop: 16 }}
          title="반려 사유"
          description={claim.lastRejectReason}
        />
      )}

      {hints.length > 0 && (
        <Alert
          type="warning"
          icon={<WarningFilled />}
          showIcon
          style={{ marginTop: 16 }}
          title="한 번 더 확인해 주세요"
          description={
            <ul style={{ margin: 0, paddingInlineStart: 18 }}>
              {hints.map((h) => (
                <li key={h}>{h}</li>
              ))}
            </ul>
          }
        />
      )}

      <Section title={`사용 내역 ${claim.items.length}건`} extra={<Money value={claim.totalAmount} strong />}>
        <Table<ClaimItem>
          rowKey="claimItemId"
          size="small"
          pagination={false}
          dataSource={claim.items}
          columns={[
            {
              title: '사용 일시',
              dataIndex: 'transactedAt',
              width: 130,
              render: (v: string) => <span className="num">{formatDateTime(v)}</span>,
            },
            {
              title: '가맹점 · 용도',
              key: 'merchant',
              render: (_, row) => (
                <div>
                  <div style={{ fontWeight: 500 }}>{row.merchantName}</div>
                  <div style={{ fontSize: 12, color: colors.muted }}>
                    {row.accountName ?? '계정과목 없음'} · {row.purpose ?? '용도 없음'}
                  </div>
                </div>
              ),
            },
            {
              title: '금액',
              dataIndex: 'totalAmount',
              align: 'right',
              width: 110,
              render: (v: number) => <Money value={v} />,
            },
          ]}
        />
      </Section>

      <Section title="부서 배부">
        <Flex vertical gap={6}>
          {claim.allocations.map((a) => (
            <Flex key={a.departmentCode} align="center" gap={10}>
              <span style={{ width: 90 }}>{a.departmentName}</span>
              <div style={{ flex: 1, height: 8, borderRadius: 4, background: '#eef0f4', overflow: 'hidden' }}>
                <div style={{ width: `${a.rate}%`, height: '100%', background: colors.primary }} />
              </div>
              <span className="num" style={{ width: 44, textAlign: 'right' }}>
                {a.rate}%
              </span>
              <Money
                value={Math.floor((claim.totalAmount * a.rate) / 100)}
                style={{ width: 96, textAlign: 'right', color: colors.muted, fontSize: 12 }}
              />
            </Flex>
          ))}
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            부서별 금액은 참고용이에요. 원 미만 끝전은 월 마감 때 서버가 계산해요.
          </Typography.Text>
        </Flex>
      </Section>

      <Section title="결재 이력">
        {claim.history.length === 0 ? (
          <Typography.Text type="secondary">아직 상신하지 않았어요.</Typography.Text>
        ) : (
          <Timeline
            items={claim.history.map((h) => ({
              color: h.actionType === 'REJECT' ? 'red' : h.actionType === 'APPROVE' ? 'green' : 'blue',
              content: (
                <div>
                  <Flex gap={8} align="baseline">
                    <Typography.Text strong>{APPROVAL_ACTION[h.actionType].label}</Typography.Text>
                    <Typography.Text>{h.actorName}</Typography.Text>
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      {formatDateTime(h.actedAt)}
                    </Typography.Text>
                  </Flex>
                  {h.reason && <div style={{ color: colors.muted, fontSize: 13 }}>{h.reason}</div>}
                </div>
              ),
            }))}
          />
        )}
      </Section>
    </>
  )
}
