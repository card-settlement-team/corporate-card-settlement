import {
  AuditOutlined,
  BankOutlined,
  CalendarOutlined,
  CheckCircleFilled,
  CreditCardOutlined,
  FileAddOutlined,
  ReconciliationOutlined,
  RightOutlined,
  WalletOutlined,
} from '@ant-design/icons'
import { useQuery } from '@tanstack/react-query'
import { Button, Card, Col, Flex, Row, Skeleton, Steps, Typography } from 'antd'
import dayjs from 'dayjs'
import type { ReactNode } from 'react'
import { useNavigate } from 'react-router-dom'
import { getHomeSummary, homeKeys } from '../api/home'
import type { HomeSummary } from '../api/types'
import { colors, toneColors, type Tone } from '../app/theme'
import { hasRole, useSession } from '../auth/session'
import { ErrorAlert } from '../components/ErrorAlert'
import { PageHeader } from '../components/PageHeader'
import { StatCard } from '../components/StatCard'
import { StatusTag } from '../components/StatusTag'
import { CLOSING_STATUS } from '../lib/codes'
import { formatMonth } from '../lib/format'
import { POLL_SLOW_MS } from '../lib/polling'

interface Todo {
  key: string
  icon: ReactNode
  tone: Tone
  title: string
  description: string
  action: string
  to: string
}

/** 홈 요약 숫자로 "지금 할 일"을 만든다. 할 일이 없으면 빈 목록. */
function buildTodos(d: HomeSummary, roles: { approver: boolean; finance: boolean }): Todo[] {
  const todos: Todo[] = []
  if (d.unclaimedCount > 0) {
    todos.push({
      key: 'unclaimed',
      icon: <FileAddOutlined />,
      tone: 'primary',
      title: `결의에 담지 않은 카드 내역 ${d.unclaimedCount}건`,
      description: '용도와 계정과목만 적으면 바로 결의를 올릴 수 있어요.',
      action: '결의 작성',
      to: '/my/claims/new',
    })
  }
  if (roles.approver && (d.pendingApprovalCount ?? 0) > 0) {
    todos.push({
      key: 'approval',
      icon: <AuditOutlined />,
      tone: 'warning',
      title: `결재를 기다리는 결의 ${d.pendingApprovalCount}건`,
      description: '부서원이 올린 결의를 확인하고 승인하거나 반려해 주세요.',
      action: '결재함',
      to: '/approvals',
    })
  }
  if (roles.finance) {
    if (d.closingStatus === 'OPEN' || d.closingStatus === 'MISMATCH') {
      todos.push({
        key: 'closing',
        icon: <CalendarOutlined />,
        tone: d.closingStatus === 'MISMATCH' ? 'danger' : 'violet',
        title:
          d.closingStatus === 'MISMATCH'
            ? `${formatMonth(d.closingMonth)} 청구 대사가 맞지 않아요`
            : `${formatMonth(d.closingMonth)} 마감을 시작할 수 있어요`,
        description:
          d.closingStatus === 'MISMATCH'
            ? '불일치 내역을 확인하고 마감을 다시 실행해 주세요.'
            : '부서 배부와 카드사 청구 대사를 한 번에 진행해요.',
        action: '월 마감',
        to: '/finance/closings',
      })
    }
    if ((d.processingTransferCount ?? 0) > 0) {
      todos.push({
        key: 'transfer',
        icon: <BankOutlined />,
        tone: 'warning',
        title: `처리 중인 카드 대금 이체 ${d.processingTransferCount}건`,
        description: '은행 응답을 기다리는 중이에요. 서버가 30초마다 다시 확인해요.',
        action: '이체 현황',
        to: '/finance/transfers',
      })
    }
    if ((d.reconMismatchCount ?? 0) > 0) {
      todos.push({
        key: 'recon',
        icon: <ReconciliationOutlined />,
        tone: 'danger',
        title: `대사 불일치 ${d.reconMismatchCount}건`,
        description: '우리 기록과 카드사·은행 기록이 다른 내역이 있어요.',
        action: '대사 결과',
        to: '/finance/reconciliations',
      })
    }
  }
  return todos
}

/** 월말 정산 단계. 홈 요약 값만으로 지금 어디까지 왔는지 보여 준다. */
function MonthEndSteps({ d }: { d: HomeSummary }) {
  const closing = d.closingStatus
  const confirmed = closing === 'CONFIRMED'
  const processing = (d.processingTransferCount ?? 0) > 0
  const mismatch = (d.reconMismatchCount ?? 0) > 0

  let current = 0
  let status: 'wait' | 'process' | 'finish' | 'error' = 'process'
  if (closing === 'MISMATCH') {
    current = 1
    status = 'error'
  } else if (closing === 'CLOSING') {
    current = 0
  } else if (confirmed) {
    current = processing ? 2 : 3
    status = mismatch ? 'error' : 'process'
  }

  return (
    <Steps
      current={current}
      status={status}
      size="small"
      items={[
        { title: '월 마감', content: '부서 배부' },
        { title: '청구 대사', content: '카드사 청구액 비교' },
        { title: '대금 이체', content: '카드사 계좌로' },
        { title: '이체 대사', content: '은행 기록 비교' },
      ]}
    />
  )
}

function SectionTitle({ children, extra }: { children: ReactNode; extra?: ReactNode }) {
  return (
    <Flex justify="space-between" align="center" style={{ margin: '28px 0 12px' }}>
      <Typography.Title level={5} style={{ margin: 0 }}>
        {children}
      </Typography.Title>
      {extra}
    </Flex>
  )
}

/** 권한별 요약 카드(기획서 6장, API-HOME-001). 30초마다 조회. */
export function HomePage() {
  const session = useSession()
  const navigate = useNavigate()
  const user = session?.user
  const isApprover = hasRole(user, 'APPROVER')
  const isFinance = hasRole(user, 'FINANCE')
  const summary = useQuery({
    queryKey: homeKeys.summary,
    queryFn: getHomeSummary,
    refetchInterval: POLL_SLOW_MS,
  })

  const header = (
    <PageHeader
      title={`안녕하세요, ${user?.name ?? ''}님`}
      description={`${dayjs().format('YYYY년 M월 D일 dddd')} · ${user?.departmentName} ${user?.position}`}
      extra={
        <Button type="primary" icon={<FileAddOutlined />} onClick={() => navigate('/my/claims/new')}>
          지출결의 작성
        </Button>
      }
    />
  )

  if (summary.isPending) {
    return (
      <>
        {header}
        <Skeleton active paragraph={{ rows: 6 }} />
      </>
    )
  }
  if (summary.isError) {
    return (
      <>
        {header}
        <ErrorAlert error={summary.error} />
      </>
    )
  }

  const d = summary.data
  const todos = buildTodos(d, { approver: isApprover, finance: isFinance })

  return (
    <>
      {header}

      <Row gutter={[16, 16]}>
        <Col xs={24} sm={12} xl={isApprover ? 8 : 12}>
          <StatCard
            label={`${dayjs().format('M월')} 내 카드 사용액`}
            value={d.monthlyUsageAmount.toLocaleString('ko-KR')}
            unit="원"
            icon={<WalletOutlined />}
            tone="primary"
            hint="자동 수집된 승인 내역 기준"
            onClick={() => navigate('/my/card-transactions')}
          />
        </Col>
        <Col xs={24} sm={12} xl={isApprover ? 8 : 12}>
          <StatCard
            label="결의에 담지 않은 카드 내역"
            value={d.unclaimedCount}
            unit="건"
            icon={<CreditCardOutlined />}
            tone={d.unclaimedCount > 0 ? 'warning' : 'success'}
            hint={d.unclaimedCount > 0 ? '용도를 적어 결의를 올려 주세요' : '모두 결의했어요'}
            onClick={() => navigate('/my/card-transactions')}
          />
        </Col>
        {isApprover && (
          <Col xs={24} sm={12} xl={8}>
            <StatCard
              label="결재 대기"
              value={d.pendingApprovalCount ?? 0}
              unit="건"
              icon={<AuditOutlined />}
              tone={(d.pendingApprovalCount ?? 0) > 0 ? 'danger' : 'success'}
              hint="부서원이 올린 결의"
              onClick={() => navigate('/approvals')}
            />
          </Col>
        )}
      </Row>

      <SectionTitle>지금 할 일</SectionTitle>
      <Card className="surface-card" styles={{ body: { padding: todos.length ? 8 : 24 } }}>
        {todos.length === 0 ? (
          <Flex align="center" gap={12}>
            <CheckCircleFilled style={{ fontSize: 22, color: colors.success }} />
            <div>
              <div style={{ fontWeight: 600 }}>처리할 일이 없어요</div>
              <Typography.Text type="secondary">새 카드 내역이나 결재 요청이 오면 여기에 보여 드릴게요.</Typography.Text>
            </div>
          </Flex>
        ) : (
          todos.map((t, i) => {
            const tc = toneColors(t.tone)
            return (
              <Flex
                key={t.key}
                align="center"
                gap={14}
                style={{
                  padding: '14px 16px',
                  borderTop: i === 0 ? undefined : `1px solid ${colors.border}`,
                }}
              >
                <div
                  style={{
                    width: 38,
                    height: 38,
                    borderRadius: 10,
                    background: tc.bg,
                    color: tc.fg,
                    display: 'grid',
                    placeItems: 'center',
                    fontSize: 17,
                    flexShrink: 0,
                  }}
                >
                  {t.icon}
                </div>
                <div style={{ flex: 1, minWidth: 0 }}>
                  <div style={{ fontWeight: 600 }}>{t.title}</div>
                  <Typography.Text type="secondary" style={{ fontSize: 13 }}>
                    {t.description}
                  </Typography.Text>
                </div>
                <Button onClick={() => navigate(t.to)}>
                  {t.action} <RightOutlined style={{ fontSize: 10 }} />
                </Button>
              </Flex>
            )
          })
        )}
      </Card>

      {isFinance && (
        <>
          <SectionTitle
            extra={
              <Flex align="center" gap={8}>
                <Typography.Text type="secondary">{formatMonth(d.closingMonth)}</Typography.Text>
                <StatusTag codes={CLOSING_STATUS} value={d.closingStatus} />
              </Flex>
            }
          >
            월말 정산
          </SectionTitle>
          <Card className="surface-card" styles={{ body: { padding: '24px 24px 20px' } }}>
            <MonthEndSteps d={d} />
          </Card>

          <Row gutter={[16, 16]} style={{ marginTop: 16 }}>
            <Col xs={24} md={8}>
              <StatCard
                label={`${formatMonth(d.closingMonth)} 마감`}
                value={<StatusTag codes={CLOSING_STATUS} value={d.closingStatus} />}
                icon={<CalendarOutlined />}
                tone="violet"
                hint="부서 배부 → 청구 대사 → 확정"
                onClick={() => navigate('/finance/closings')}
              />
            </Col>
            <Col xs={24} md={8}>
              <StatCard
                label="처리 중인 이체"
                value={d.processingTransferCount ?? 0}
                unit="건"
                icon={<BankOutlined />}
                tone={(d.processingTransferCount ?? 0) > 0 ? 'warning' : 'neutral'}
                hint="은행 응답 대기·재조회 중"
                onClick={() => navigate('/finance/transfers')}
              />
            </Col>
            <Col xs={24} md={8}>
              <StatCard
                label="대사 불일치"
                value={d.reconMismatchCount ?? 0}
                unit="건"
                icon={<ReconciliationOutlined />}
                tone={(d.reconMismatchCount ?? 0) > 0 ? 'danger' : 'success'}
                hint="카드사 청구·은행 이체 대사"
                onClick={() => navigate('/finance/reconciliations')}
              />
            </Col>
          </Row>
        </>
      )}
    </>
  )
}
