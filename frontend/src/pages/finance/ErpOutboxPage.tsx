import { CheckCircleFilled, ClockCircleOutlined, CloudUploadOutlined, SyncOutlined } from '@ant-design/icons'
import { useQuery } from '@tanstack/react-query'
import { Alert, Button, Card, Col, Empty, Flex, Row, Segmented, Table, Tooltip, Typography } from 'antd'
import type { TableProps } from 'antd'
import dayjs from 'dayjs'
import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { erpKeys, getErpOutbox } from '../../api/erp'
import type { ErpOutboxItem, OutboxStatus } from '../../api/types'
import { colors } from '../../app/theme'
import { ErrorAlert } from '../../components/ErrorAlert'
import { PageHeader } from '../../components/PageHeader'
import { StatCard } from '../../components/StatCard'
import { StatusTag } from '../../components/StatusTag'
import { OUTBOX_STATUS } from '../../lib/codes'
import { formatDateTime, formatDateTimeSec } from '../../lib/format'
import { POLL_FAST_MS } from '../../lib/polling'

// ERP 전송 현황(기획서 4장 ERP-01, 5.4, 6장, API-ERP-001, DEC-40·44)
// - 결의 승인·반대 분개 때 전표와 같은 트랜잭션에서 아웃박스 행을 넣고, 전송 작업이 10초마다 모의 ERP로 보낸다.
// - ERP 장애면 승인은 그대로 성공하고 행만 '재시도 대기'가 된다. 30초부터 두 배씩 최대 10분 간격으로 다시 보낸다.
// - 같은 전표번호를 멱등키로 다시 보내므로 ERP에는 한 건만 남는다(제어판에서 수신 건수로 확인).
// - 보낼 것이 남아 있으면 3초마다 다시 조회한다.

type Filter = 'ALL' | OutboxStatus

function useNow(active: boolean) {
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    if (!active) return
    const id = setInterval(() => setNow(Date.now()), 1000)
    return () => clearInterval(id)
  }, [active])
  return now
}

/** 상태별 건수(size=1로 불러 totalCount만 씀). poll이 true이거나 그 상태 건수가 남아 있으면 3초마다 */
function useOutboxCount(status: OutboxStatus, poll: boolean) {
  return useQuery({
    queryKey: erpKeys.list({ status, count: true }),
    queryFn: () => getErpOutbox({ status, size: 1 }),
    refetchInterval: (q) => (poll || (q.state.data?.totalCount ?? 0) > 0 ? POLL_FAST_MS : false),
  })
}

export function ErpOutboxPage() {
  const navigate = useNavigate()
  const [filter, setFilter] = useState<Filter>('ALL')
  const [page, setPage] = useState(1)

  // 보낼 것(대기·재시도 대기)이 남아 있는 동안만 3초마다 다시 조회한다
  const pending = useOutboxCount('PENDING', false)
  const retry = useOutboxCount('RETRY_WAIT', false)
  const unsent = (pending.data?.totalCount ?? 0) + (retry.data?.totalCount ?? 0)
  const polling = unsent > 0
  const sent = useOutboxCount('SENT', polling)
  // 마지막 건이 전송되어 폴링이 멈출 때 전송됨 건수를 한 번 더 맞춘다
  const refetchSent = sent.refetch
  useEffect(() => {
    if (!polling) void refetchSent()
  }, [polling, refetchSent])

  const query = { status: filter === 'ALL' ? undefined : filter, page, size: 20 }
  const list = useQuery({
    queryKey: erpKeys.list(query),
    queryFn: () => getErpOutbox(query),
    refetchInterval: polling ? POLL_FAST_MS : false,
  })

  const rows = list.data?.items ?? []
  const now = useNow(rows.some((r) => r.sendStatus === 'RETRY_WAIT'))

  const columns: TableProps<ErpOutboxItem>['columns'] = [
    {
      title: '전표번호',
      dataIndex: 'entryNo',
      render: (v: string, r) => (
        <Tooltip title="전표 상세 보기">
          <Button type="link" size="small" className="num" style={{ padding: 0 }} onClick={() => navigate(`/finance/journal-entries?entry=${r.journalEntryId}`)}>
            {v}
          </Button>
        </Tooltip>
      ),
    },
    { title: '상태', dataIndex: 'sendStatus', width: 110, render: (v: OutboxStatus) => <StatusTag codes={OUTBOX_STATUS} value={v} /> },
    { title: '재시도', dataIndex: 'retryCount', width: 80, align: 'right', render: (v: number) => <span className="num">{v}회</span> },
    {
      title: '보낸 시각',
      dataIndex: 'sentAt',
      width: 150,
      render: (v: string | null) => (v ? <span className="num">{formatDateTime(v)}</span> : <Typography.Text type="secondary">-</Typography.Text>),
    },
    {
      title: '다음 재시도',
      dataIndex: 'nextRetryAt',
      width: 170,
      render: (v: string | null) => {
        if (!v) return <Typography.Text type="secondary">-</Typography.Text>
        const left = Math.max(0, Math.ceil((dayjs(v).valueOf() - now) / 1000))
        return (
          <div>
            <span className="num">{formatDateTimeSec(v)}</span>
            <div style={{ fontSize: 12, color: colors.warning }}>
              <ClockCircleOutlined /> {left > 0 ? `${left}초 뒤` : '곧 보냄'}
            </div>
          </div>
        )
      },
    },
    {
      title: '마지막 오류',
      dataIndex: 'lastErrorMessage',
      // 전송됨이 된 뒤에도 서버는 마지막 오류를 지우지 않는다. 그때는 지난 기록으로 흐리게 보인다
      render: (v: string | null, r) =>
        v && r.sendStatus === 'SENT' ? (
          <Tooltip title="보내기 전에 났던 오류예요. 다시 보내서 전송됐어요.">
            <Typography.Text type="secondary" style={{ fontSize: 13 }}>
              {v}
            </Typography.Text>
          </Tooltip>
        ) : v ? (
          <Typography.Text type="danger" style={{ fontSize: 13 }}>
            {v}
          </Typography.Text>
        ) : (
          <Typography.Text type="secondary">-</Typography.Text>
        ),
    },
  ]

  return (
    <>
      <PageHeader
        title="ERP 전송 현황"
        description="승인으로 만든 전표를 회사 ERP로 보낸 결과예요. ERP가 멈춰도 승인은 막히지 않고, 돌아오면 같은 전표번호로 다시 보내요."
      />

      <Row gutter={[16, 16]} style={{ marginBottom: 16 }}>
        <Col xs={24} md={8}>
          <StatCard label="전송됨" value={sent.data?.totalCount ?? '-'} unit="건" icon={<CheckCircleFilled />} tone="success" onClick={() => { setFilter('SENT'); setPage(1) }} />
        </Col>
        <Col xs={24} md={8}>
          <StatCard
            label="대기"
            value={pending.data?.totalCount ?? '-'}
            unit="건"
            icon={<CloudUploadOutlined />}
            tone="neutral"
            hint="10초마다 보내요"
            onClick={() => {
              setFilter('PENDING')
              setPage(1)
            }}
          />
        </Col>
        <Col xs={24} md={8}>
          <StatCard
            label="재시도 대기"
            value={retry.data?.totalCount ?? '-'}
            unit="건"
            icon={<SyncOutlined spin={(retry.data?.totalCount ?? 0) > 0} />}
            tone={(retry.data?.totalCount ?? 0) > 0 ? 'warning' : 'neutral'}
            hint="30초부터 두 배씩, 최대 10분 간격"
            onClick={() => {
              setFilter('RETRY_WAIT')
              setPage(1)
            }}
          />
        </Col>
      </Row>

      {(retry.data?.totalCount ?? 0) > 0 && (
        <Alert
          type="warning"
          showIcon
          style={{ marginBottom: 16 }}
          title={`ERP가 응답하지 않아 ${retry.data!.totalCount}건이 재시도를 기다리고 있어요.`}
          description="결의 승인과 전표는 이미 끝났어요. ERP가 돌아오면 같은 전표번호로 다시 보내서 ERP에는 한 건만 남아요. 반대 분개는 원 전표가 먼저 전송된 뒤에 보내요."
        />
      )}

      <Card className="surface-card" styles={{ body: { padding: 0 } }}>
        <Flex justify="space-between" align="center" style={{ padding: '14px 20px' }} wrap gap={8}>
          <Segmented<Filter>
            value={filter}
            onChange={(v) => {
              setFilter(v)
              setPage(1)
            }}
            options={[
              { value: 'ALL', label: '전체' },
              { value: 'PENDING', label: '대기' },
              { value: 'RETRY_WAIT', label: '재시도 대기' },
              { value: 'SENT', label: '전송됨' },
            ]}
          />
          {unsent > 0 && (
            <Typography.Text type="secondary" style={{ fontSize: 13 }}>
              <SyncOutlined spin /> 보낼 전표가 남아 3초마다 새로 고쳐요
            </Typography.Text>
          )}
        </Flex>
        {list.isError ? (
          <div style={{ padding: 20 }}>
            <ErrorAlert error={list.error} />
          </div>
        ) : (
          <Table<ErpOutboxItem>
            rowKey="journalEntryId"
            loading={list.isPending}
            dataSource={rows}
            columns={columns}
            scroll={{ x: 900 }}
            rowClassName={(r) => (r.sendStatus === 'RETRY_WAIT' ? 'row-mismatch' : '')}
            pagination={{
              current: page,
              pageSize: 20,
              total: list.data?.totalCount ?? 0,
              onChange: setPage,
              hideOnSinglePage: true,
              showSizeChanger: false,
            }}
            locale={{ emptyText: <Empty description="보낼 전표가 아직 없어요. 결의를 승인하면 여기에 쌓여요." /> }}
          />
        )}
      </Card>
    </>
  )
}
