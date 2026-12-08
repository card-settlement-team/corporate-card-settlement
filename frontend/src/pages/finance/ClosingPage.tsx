import {
  BankOutlined,
  CalendarOutlined,
  CheckCircleFilled,
  FileSearchOutlined,
  PlayCircleOutlined,
  ReconciliationOutlined,
  RedoOutlined,
  WalletOutlined,
} from '@ant-design/icons'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  Alert,
  App,
  Button,
  Card,
  Col,
  DatePicker,
  Empty,
  Flex,
  Popconfirm,
  Progress,
  Row,
  Skeleton,
  Steps,
  Table,
  Tag,
  Tooltip,
  Typography,
} from 'antd'
import dayjs, { type Dayjs } from 'dayjs'
import { useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import {
  closingKeys,
  getAllocations,
  getCardBillRecon,
  getClosing,
  reconKeys,
  runClosing,
} from '../../api/closings'
import { homeKeys } from '../../api/home'
import type { AllocationResultItem, ClosingState, ReconItem } from '../../api/types'
import { colors } from '../../app/theme'
import { ErrorAlert } from '../../components/ErrorAlert'
import { Money } from '../../components/Money'
import { PageHeader } from '../../components/PageHeader'
import { StatCard } from '../../components/StatCard'
import { StatusTag } from '../../components/StatusTag'
import { CLOSING_STATUS } from '../../lib/codes'
import { errorMessage, isReconNotFound } from '../../lib/errors'
import { formatDateTime, formatMonth } from '../../lib/format'
import { pollWhile } from '../../lib/polling'

// 월 마감(기획서 4장 CLS-01~03, 5.3, API-CLS-001~003, RCN-001)
// 마감 실행 → 부서 배부(500건씩) → 카드사 청구 대사 → 일치면 확정, 아니면 불일치.
// 실행은 202로 바로 돌아오고, 화면은 마감 중일 때만 3초마다 상태를 조회한다.

function stepsOf(state: ClosingState) {
  const s = state.status
  if (s === 'OPEN') return { current: 0, status: 'wait' as const }
  if (s === 'CLOSING') {
    const done = state.latestRun && state.latestRun.processedCount >= state.latestRun.targetCount
    return { current: done ? 1 : 0, status: 'process' as const }
  }
  if (s === 'MISMATCH') return { current: 1, status: 'error' as const }
  return { current: 3, status: 'finish' as const }
}

export function ClosingPage() {
  const { message } = App.useApp()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const [month, setMonth] = useState<Dayjs>(() => dayjs().subtract(1, 'month').startOf('month'))
  const ym = month.format('YYYY-MM')
  const isPastMonth = ym < dayjs().format('YYYY-MM')

  const closing = useQuery({
    queryKey: closingKeys.state(ym),
    queryFn: () => getClosing(ym),
    refetchInterval: pollWhile<ClosingState>((d) => d.status === 'CLOSING'),
  })
  const state = closing.data

  // 마감 중 → 끝남으로 바뀌면 배부·대사 결과와 홈 요약을 새로 받는다
  const prevStatus = useRef<string | undefined>(undefined)
  useEffect(() => {
    const now = state?.status
    if (prevStatus.current === 'CLOSING' && now && now !== 'CLOSING') {
      queryClient.invalidateQueries({ queryKey: closingKeys.allocations(ym) })
      queryClient.invalidateQueries({ queryKey: reconKeys.all })
      queryClient.invalidateQueries({ queryKey: homeKeys.summary })
      if (now === 'CONFIRMED') message.success(`${formatMonth(ym)} 마감이 확정됐어요.`)
      else if (now === 'MISMATCH') message.error('카드사 청구액과 맞지 않는 곳이 있어요.')
    }
    prevStatus.current = now
  }, [state?.status, ym, queryClient, message])

  const run = useMutation({
    mutationFn: () => runClosing(ym),
    onSuccess: (res) => {
      queryClient.setQueryData(closingKeys.state(ym), res)
      queryClient.invalidateQueries({ queryKey: homeKeys.summary })
    },
    onError: (err) => {
      message.error(errorMessage(err))
      queryClient.invalidateQueries({ queryKey: closingKeys.state(ym) })
    },
  })

  const hasResult = !!state?.latestRun && state.status !== 'CLOSING'
  const recon = useQuery({
    queryKey: reconKeys.cardBill(ym),
    queryFn: () => getCardBillRecon(ym),
    enabled: hasResult,
  })
  const allocations = useQuery({
    queryKey: closingKeys.allocations(ym),
    queryFn: () => getAllocations(ym, { size: 1 }),
    enabled: hasResult,
  })

  const header = (
    <PageHeader
      title="월 마감"
      description="부서 배부 → 카드사 청구 대사 → 확정을 한 번에 진행해요."
      extra={
        <DatePicker
          picker="month"
          value={month}
          allowClear={false}
          format="YYYY년 M월"
          onChange={(v) => v && setMonth(v.startOf('month'))}
          disabledDate={(d) => d.isAfter(dayjs(), 'month')}
        />
      }
    />
  )

  if (closing.isPending) {
    return (
      <>
        {header}
        <Skeleton active paragraph={{ rows: 8 }} />
      </>
    )
  }
  if (closing.isError || !state) {
    return (
      <>
        {header}
        <ErrorAlert error={closing.error} />
      </>
    )
  }

  const latest = state.latestRun
  const steps = stepsOf(state)
  const percent = latest && latest.targetCount > 0 ? Math.round((latest.processedCount / latest.targetCount) * 100) : 0
  const canRun = isPastMonth && (state.status === 'OPEN' || state.status === 'MISMATCH')
  const runLabel = state.status === 'MISMATCH' ? `다시 실행 (${(latest?.runNo ?? 0) + 1}회차)` : '마감 실행'
  const runDisabledReason = !isPastMonth
    ? '아직 끝나지 않은 달은 마감할 수 없어요'
    : state.status === 'CLOSING'
      ? '마감이 진행 중이에요'
      : state.status === 'CONFIRMED'
        ? '이미 확정된 달이에요'
        : undefined

  return (
    <>
      {header}

      {/* 상태 */}
      <Card className="surface-card" styles={{ body: { padding: 24 } }}>
        <Flex justify="space-between" align="flex-start" gap={24} wrap>
          <div style={{ flex: 1, minWidth: 320 }}>
            <Flex align="center" gap={10}>
              <Typography.Title level={4} style={{ margin: 0 }}>
                {formatMonth(ym)} 마감
              </Typography.Title>
              <StatusTag codes={CLOSING_STATUS} value={state.status} />
              {latest && (
                <Typography.Text type="secondary" style={{ fontSize: 13 }}>
                  {latest.runNo}회차 · 시작 {formatDateTime(latest.startedAt)}
                  {latest.finishedAt ? ` · 끝 ${formatDateTime(latest.finishedAt)}` : ''}
                </Typography.Text>
              )}
            </Flex>
            <Steps
              style={{ marginTop: 20 }}
              size="small"
              current={steps.current}
              status={steps.status}
              items={[
                { title: '부서 배부', content: '500건씩 나눠 처리' },
                { title: '카드사 청구 대사', content: '총액·건수 비교' },
                { title: '확정', content: '전표 변경 잠금' },
              ]}
            />
          </div>
          <Flex vertical gap={8} align="flex-end">
            <Tooltip title={runDisabledReason}>
              <Popconfirm
                title={`${formatMonth(ym)} 마감을 ${state.status === 'MISMATCH' ? '다시 ' : ''}시작할까요?`}
                description={
                  <div style={{ maxWidth: 280 }}>
                    마감 중에는 이 달 결의를 승인할 수 없어요. 이미 배부한 전표는 다시 반영되지 않아요.
                  </div>
                }
                okText="시작"
                cancelText="취소"
                onConfirm={() => run.mutate()}
                disabled={!canRun}
              >
                <Button
                  type="primary"
                  size="large"
                  icon={state.status === 'MISMATCH' ? <RedoOutlined /> : <PlayCircleOutlined />}
                  disabled={!canRun}
                  loading={run.isPending}
                >
                  {runLabel}
                </Button>
              </Popconfirm>
            </Tooltip>
          </Flex>
        </Flex>

        {state.status === 'CLOSING' && latest && (
          <div style={{ marginTop: 20 }}>
            <Flex justify="space-between" style={{ marginBottom: 4 }}>
              <Typography.Text>
                부서 배부 중 <span className="num">{latest.processedCount.toLocaleString('ko-KR')}</span> /{' '}
                <span className="num">{latest.targetCount.toLocaleString('ko-KR')}</span>건
              </Typography.Text>
              <Typography.Text type="secondary">3초마다 새로 고쳐요</Typography.Text>
            </Flex>
            <Progress percent={percent} status="active" strokeColor={colors.primary} />
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              서버가 멈춰도 다시 켜지면 처리한 위치부터 이어서 해요. 마감 중에는 이 달 결의 승인이 막혀요.
            </Typography.Text>
          </div>
        )}

        {state.status === 'OPEN' && (
          <Alert
            style={{ marginTop: 20 }}
            type="info"
            showIcon
            title={isPastMonth ? '아직 마감하지 않은 달이에요.' : '아직 끝나지 않은 달이에요.'}
            description={
              isPastMonth
                ? '마감을 실행하면 승인된 전표를 부서별로 나누고, 카드사 청구액과 맞춰 봐요.'
                : '달이 끝난 뒤에 마감할 수 있어요.'
            }
          />
        )}
        {state.status === 'CONFIRMED' && (
          <Alert
            style={{ marginTop: 20 }}
            type="success"
            showIcon
            title="마감이 확정됐어요. 이 달 전표는 더 이상 바꿀 수 없어요."
            description="이제 카드사에 대금을 이체할 수 있어요."
            action={
              <Button type="primary" icon={<BankOutlined />} onClick={() => navigate('/finance/transfers')}>
                카드 대금 이체
              </Button>
            }
          />
        )}
        {state.status === 'MISMATCH' && (
          <Alert
            style={{ marginTop: 20 }}
            type="error"
            showIcon
            title="카드사 청구액과 우리 전표가 맞지 않아 확정하지 않았어요."
            description="불일치 내역을 확인하고 원인을 고친 뒤 다시 실행해 주세요. 그 사이 이 달 결의는 승인할 수 있어요."
            action={
              <Button icon={<FileSearchOutlined />} onClick={() => navigate(`/finance/reconciliations?tab=card&month=${ym}`)}>
                불일치 내역 보기
              </Button>
            }
          />
        )}
      </Card>

      {/* 요약 숫자 */}
      {latest && (
        <Row gutter={[16, 16]} style={{ marginTop: 16 }}>
          <Col xs={24} md={8}>
            <StatCard
              label="대상 전표"
              value={latest.targetCount.toLocaleString('ko-KR')}
              unit="건"
              icon={<CalendarOutlined />}
              tone="violet"
              hint={`처리 ${latest.processedCount.toLocaleString('ko-KR')}건`}
            />
          </Col>
          <Col xs={24} md={8}>
            <StatCard
              label="배부 합계"
              value={latest.allocatedTotalAmount.toLocaleString('ko-KR')}
              unit="원"
              icon={<WalletOutlined />}
              tone="primary"
              hint="전표의 비용(공급가) 합계를 끝전까지 나눴어요"
            />
          </Col>
          <Col xs={24} md={8}>
            <StatCard
              label="카드사 청구 대사"
              value={
                state.cardBillRecon ? (
                  <span>
                    {state.cardBillRecon.matchCount}
                    <span style={{ fontSize: 15, color: colors.muted, fontWeight: 500 }}> 일치</span>{' '}
                    <span style={{ color: state.cardBillRecon.mismatchCount ? colors.danger : undefined }}>
                      {state.cardBillRecon.mismatchCount}
                    </span>
                    <span style={{ fontSize: 15, color: colors.muted, fontWeight: 500 }}> 불일치</span>
                  </span>
                ) : (
                  '-'
                )
              }
              icon={<ReconciliationOutlined />}
              tone={state.cardBillRecon?.mismatchCount ? 'danger' : 'success'}
              hint="카드사별 총액·건수"
              onClick={() => navigate(`/finance/reconciliations?tab=card&month=${ym}`)}
            />
          </Col>
        </Row>
      )}

      {hasResult && (
        <Row gutter={[16, 16]} style={{ marginTop: 16 }}>
          <Col xs={24} xl={12}>
            <Card className="surface-card" title="카드사 청구 대사" style={{ height: '100%' }}>
              {recon.isPending ? (
                <Skeleton active />
              ) : recon.isError && isReconNotFound(recon.error) ? (
                <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="이 달에 대사할 카드사 청구가 없어요" />
              ) : recon.isError ? (
                <ErrorAlert error={recon.error} />
              ) : (
                <Table<ReconItem>
                  size="small"
                  rowKey={(r) => `${r.cardCompanyCode}`}
                  pagination={false}
                  dataSource={recon.data.items.filter((i) => i.level === 'SUMMARY')}
                  columns={[
                    { title: '카드사', dataIndex: 'cardCompanyName' },
                    {
                      title: '우리 전표',
                      dataIndex: 'expectedAmount',
                      align: 'right',
                      render: (v: number) => <Money value={v} />,
                    },
                    {
                      title: '카드사 청구',
                      dataIndex: 'actualAmount',
                      align: 'right',
                      render: (v: number) => <Money value={v} />,
                    },
                    {
                      title: '차이',
                      dataIndex: 'differenceAmount',
                      align: 'right',
                      render: (v: number) => <Money value={v} signed highlightNonZero />,
                    },
                    {
                      title: '결과',
                      dataIndex: 'matched',
                      align: 'center',
                      render: (v: boolean) => (v ? <Tag color="success">일치</Tag> : <Tag color="error">불일치</Tag>),
                    },
                  ]}
                />
              )}
            </Card>
          </Col>
          <Col xs={24} xl={12}>
            <Card className="surface-card" title="부서 배부 결과" style={{ height: '100%' }}>
              {allocations.isPending ? (
                <Skeleton active />
              ) : allocations.isError ? (
                <ErrorAlert error={allocations.error} />
              ) : (
                <Table
                  size="small"
                  rowKey="departmentCode"
                  pagination={false}
                  dataSource={allocations.data.summary}
                  expandable={{
                    expandedRowRender: (row) => <DepartmentDetail month={ym} departmentCode={row.departmentCode} />,
                  }}
                  columns={[
                    { title: '부서', dataIndex: 'departmentName' },
                    {
                      title: '전표',
                      dataIndex: 'entryCount',
                      align: 'right',
                      render: (v: number) => <span className="num">{v.toLocaleString('ko-KR')}건</span>,
                    },
                    {
                      title: '배부액',
                      dataIndex: 'allocatedAmount',
                      align: 'right',
                      render: (v: number) => <Money value={v} strong />,
                    },
                    {
                      title: '비중',
                      key: 'share',
                      width: 110,
                      render: (_, row) => {
                        const share = allocations.data.totalAllocatedAmount
                          ? (row.allocatedAmount / allocations.data.totalAllocatedAmount) * 100
                          : 0
                        return <Progress percent={Math.round(share)} size="small" strokeColor={colors.primary} />
                      },
                    },
                  ]}
                  summary={() => (
                    <Table.Summary.Row>
                      <Table.Summary.Cell index={0} colSpan={3}>
                        <b>합계</b>
                      </Table.Summary.Cell>
                      <Table.Summary.Cell index={1} align="right">
                        <Money value={allocations.data.totalAllocatedAmount} strong />
                      </Table.Summary.Cell>
                      <Table.Summary.Cell index={2} />
                    </Table.Summary.Row>
                  )}
                />
              )}
            </Card>
          </Col>
        </Row>
      )}

      {/* 실행 이력 */}
      {latest && (
        <Card className="surface-card" title="실행 이력" style={{ marginTop: 16 }}>
          <Table
            size="small"
            rowKey="runNo"
            pagination={false}
            dataSource={[
              ...state.runs,
              { runNo: latest.runNo, status: state.status, startedAt: latest.startedAt, finishedAt: latest.finishedAt },
            ].reverse()}
            columns={[
              { title: '회차', dataIndex: 'runNo', width: 80, render: (v: number) => `${v}회차` },
              {
                title: '결과',
                dataIndex: 'status',
                width: 100,
                render: (v: ClosingState['status']) => <StatusTag codes={CLOSING_STATUS} value={v} />,
              },
              { title: '시작', dataIndex: 'startedAt', render: (v: string) => formatDateTime(v) },
              { title: '끝', dataIndex: 'finishedAt', render: (v: string | null) => formatDateTime(v) },
            ]}
          />
        </Card>
      )}

      {!latest && state.status === 'OPEN' && (
        <Card className="surface-card" style={{ marginTop: 16 }}>
          <Empty
            image={<CheckCircleFilled style={{ fontSize: 40, color: '#d1d5db' }} />}
            description="마감을 실행하면 부서 배부 결과와 청구 대사 결과가 여기에 보여요."
          />
        </Card>
      )}

      {run.error ? <ErrorAlert error={run.error} style={{ marginTop: 16 }} /> : null}
    </>
  )
}

/** 부서를 펼치면 전표별 배부 내역(끝전을 더한 줄 표시) */
function DepartmentDetail({ month, departmentCode }: { month: string; departmentCode: string }) {
  const [page, setPage] = useState(1)
  const detail = useQuery({
    queryKey: [...closingKeys.allocations(month, departmentCode), page],
    queryFn: () => getAllocations(month, { departmentCode, page, size: 10 }),
  })
  if (detail.isError) return <ErrorAlert error={detail.error} />
  return (
    <Table<AllocationResultItem>
      size="small"
      rowKey={(r) => `${r.journalEntryId}-${r.departmentCode}`}
      loading={detail.isPending}
      dataSource={detail.data?.items ?? []}
      pagination={{
        current: page,
        pageSize: 10,
        total: detail.data?.totalCount ?? 0,
        onChange: setPage,
        size: 'small',
        showSizeChanger: false,
      }}
      columns={[
        { title: '전표번호', dataIndex: 'entryNo', render: (v: string) => <span className="num">{v}</span> },
        {
          title: '원 금액',
          dataIndex: 'baseAmount',
          align: 'right',
          render: (v: number) => (
            <Flex justify="flex-end" gap={6}>
              {v < 0 && <Tag color="purple">반대 분개</Tag>}
              <Money value={v} />
            </Flex>
          ),
        },
        { title: '비율', dataIndex: 'rate', align: 'right', render: (v: number) => `${v}%` },
        {
          title: '배부액',
          dataIndex: 'allocatedAmount',
          align: 'right',
          render: (v: number, r) => (
            <Flex justify="flex-end" gap={6}>
              {r.remainder && (
                <Tooltip title="원 미만을 버리고 남은 끝전을 비율이 가장 큰 부서에 더했어요">
                  <Tag color="gold">끝전</Tag>
                </Tooltip>
              )}
              <Money value={v} />
            </Flex>
          ),
        },
      ]}
    />
  )
}
