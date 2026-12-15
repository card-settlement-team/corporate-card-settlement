import { CreditCardOutlined, FileAddOutlined, StopOutlined, WalletOutlined } from '@ant-design/icons'
import { useQuery } from '@tanstack/react-query'
import { Button, Card, Col, DatePicker, Empty, Flex, Row, Segmented, Table, Tag, Tooltip, Typography } from 'antd'
import type { TableProps } from 'antd'
import dayjs, { type Dayjs } from 'dayjs'
import { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { cardKeys, getMyCardTransactions } from '../../api/cards'
import type { CardTransaction } from '../../api/types'
import { colors } from '../../app/theme'
import { ErrorAlert } from '../../components/ErrorAlert'
import { Money } from '../../components/Money'
import { PageHeader } from '../../components/PageHeader'
import { StatCard } from '../../components/StatCard'
import { StatusTag } from '../../components/StatusTag'
import { CLAIM_STATUS, TRANSACTION_TYPE } from '../../lib/codes'
import { formatDateTime, formatMonth } from '../../lib/format'

// 내 카드 사용 내역(기획서 6장, API-CARD-001)
// 카드사에서 자동으로 받은 승인·취소 내역. 결의에 담지 않은 내역을 골라 바로 결의를 작성한다.
// 한 결의에는 같은 달 내역만 담을 수 있어서(DEC-30) 월 단위로 본다.

type Filter = 'all' | 'unclaimed' | 'claimed'

export interface ClaimPrefill {
  month: string
  cardTransactionIds: number[]
}

export function CardTransactionsPage() {
  const navigate = useNavigate()
  const [month, setMonth] = useState<Dayjs>(() => dayjs().subtract(1, 'month').startOf('month'))
  // 고른 뒤 드롭다운이 열린 채 남는 경우가 있어 열림 상태를 직접 관리한다
  const [pickerOpen, setPickerOpen] = useState(false)
  const [filter, setFilter] = useState<Filter>('all')
  const [selectedIds, setSelectedIds] = useState<number[]>([])

  const end = month.endOf('month')
  const query = {
    from: month.format('YYYY-MM-DD'),
    to: (end.isAfter(dayjs()) ? dayjs() : end).format('YYYY-MM-DD'),
    page: 1,
    size: 100,
  }
  const list = useQuery({ queryKey: cardKeys.my(query), queryFn: () => getMyCardTransactions(query) })
  const all = list.data?.items ?? []

  const isClaimable = (t: CardTransaction) => t.transactionType === 'APPROVAL' && !t.canceled && t.claimId === null
  const rows = all.filter((t) =>
    filter === 'unclaimed' ? isClaimable(t) : filter === 'claimed' ? t.claimId !== null : true,
  )
  const approvals = all.filter((t) => t.transactionType === 'APPROVAL' && !t.canceled)
  const usage = approvals.reduce((s, t) => s + t.totalAmount, 0)
  const unclaimed = all.filter(isClaimable)
  const canceledCount = all.filter((t) => t.canceled).length
  const selectedSum = all.filter((t) => selectedIds.includes(t.cardTransactionId)).reduce((s, t) => s + t.totalAmount, 0)

  const goClaim = (ids: number[]) => {
    const prefill: ClaimPrefill = { month: month.format('YYYY-MM'), cardTransactionIds: ids }
    navigate('/my/claims/new', { state: { prefill } })
  }

  const columns: TableProps<CardTransaction>['columns'] = [
    { title: '사용 일시', dataIndex: 'transactedAt', width: 150, render: (v: string) => <span className="num">{formatDateTime(v)}</span> },
    {
      title: '가맹점',
      dataIndex: 'merchantName',
      render: (v: string, r) => (
        <div>
          <span style={{ textDecoration: r.canceled ? 'line-through' : undefined, color: r.canceled ? colors.muted : undefined }}>{v}</span>
          <div className="num" style={{ fontSize: 12, color: colors.muted }}>
            •••• {r.cardNoLast4} · 승인번호 {r.approvalNo}
          </div>
        </div>
      ),
    },
    {
      title: '구분',
      dataIndex: 'transactionType',
      width: 80,
      render: (v: CardTransaction['transactionType']) => <StatusTag codes={TRANSACTION_TYPE} value={v} />,
    },
    {
      title: '금액',
      dataIndex: 'totalAmount',
      align: 'right',
      width: 150,
      render: (v: number, r) => (
        <div>
          <Money value={r.transactionType === 'CANCEL' ? -v : v} strong style={{ color: r.canceled || r.transactionType === 'CANCEL' ? colors.muted : undefined }} />
          <div className="num" style={{ fontSize: 11, color: colors.muted }}>
            공급가 {r.supplyAmount.toLocaleString('ko-KR')} · 부가세 {r.vatAmount.toLocaleString('ko-KR')}
          </div>
        </div>
      ),
    },
    {
      title: '결의',
      key: 'claim',
      width: 170,
      render: (_, r) => {
        if (r.transactionType === 'CANCEL') return <Typography.Text type="secondary">취소 내역</Typography.Text>
        if (r.canceled)
          return (
            <Tooltip title="취소된 승인은 결의에 담을 수 없습니다">
              <Tag color="volcano">취소됨</Tag>
            </Tooltip>
          )
        if (r.claimId)
          return (
            <Flex gap={6} align="center">
              <StatusTag codes={CLAIM_STATUS} value={r.claimStatus} />
              <Button type="link" size="small" style={{ padding: 0 }} onClick={() => navigate(`/my/claims?open=${r.claimId}`)}>
                결의 {r.claimId}
              </Button>
            </Flex>
          )
        return <Tag color="gold">결의 전</Tag>
      },
    },
  ]

  return (
    <>
      <PageHeader
        title="카드 사용 내역"
        description="카드사에서 자동 수신한 사용 내역입니다."
        extra={
          <DatePicker
            picker="month"
            value={month}
            open={pickerOpen}
            onOpenChange={setPickerOpen}
            allowClear={false}
            format="YYYY년 M월"
            onChange={(v) => {
              setPickerOpen(false)
              if (!v) return
              setMonth(v.startOf('month'))
              setSelectedIds([])
            }}
            disabledDate={(d) => d.isAfter(dayjs(), 'month')}
          />
        }
      />

      <Row gutter={[16, 16]} style={{ marginBottom: 16 }}>
        <Col xs={24} md={8}>
          <StatCard label={`${formatMonth(month.format('YYYY-MM'))} 사용액`} value={usage.toLocaleString('ko-KR')} unit="원" icon={<WalletOutlined />} tone="primary" hint={`승인 ${approvals.length}건(취소 제외)`} />
        </Col>
        <Col xs={24} md={8}>
          <StatCard
            label="결의에 담지 않은 내역"
            value={unclaimed.length}
            unit="건"
            icon={<CreditCardOutlined />}
            tone={unclaimed.length ? 'warning' : 'success'}
            hint={unclaimed.length ? '선택 후 결의를 작성해 주세요' : '모두 결의 완료'}
            onClick={() => setFilter('unclaimed')}
          />
        </Col>
        <Col xs={24} md={8}>
          <StatCard label="카드사 취소" value={canceledCount} unit="건" icon={<StopOutlined />} tone="neutral" hint="결의 대상 아님" />
        </Col>
      </Row>

      <Card className="surface-card" styles={{ body: { padding: 0 } }}>
        <Flex justify="space-between" align="center" style={{ padding: '14px 20px' }} gap={8} wrap>
          <Segmented<Filter>
            value={filter}
            onChange={setFilter}
            options={[
              { value: 'all', label: `전체 ${all.length}` },
              { value: 'unclaimed', label: `결의 전 ${unclaimed.length}` },
              { value: 'claimed', label: '결의함' },
            ]}
          />
          <Button
            type="primary"
            icon={<FileAddOutlined />}
            disabled={unclaimed.length === 0}
            onClick={() => goClaim(selectedIds.length ? selectedIds : [])}
          >
            {selectedIds.length ? `선택한 ${selectedIds.length}건으로 결의 작성` : '결의 작성'}
          </Button>
        </Flex>
        {list.isError ? (
          <div style={{ padding: 20 }}>
            <ErrorAlert error={list.error} />
          </div>
        ) : (
          <Table<CardTransaction>
            rowKey="cardTransactionId"
            loading={list.isPending}
            dataSource={rows}
            columns={columns}
            pagination={{ pageSize: 20, hideOnSinglePage: true, showSizeChanger: false }}
            rowSelection={{
              selectedRowKeys: selectedIds,
              onChange: (keys) => setSelectedIds(keys as number[]),
              getCheckboxProps: (r) => ({ disabled: !isClaimable(r) }),
            }}
            locale={{ emptyText: <Empty description="해당 월 카드 내역이 없습니다" /> }}
          />
        )}
        {selectedIds.length > 0 && (
          <Flex justify="flex-end" style={{ padding: '12px 20px', borderTop: `1px solid ${colors.border}` }}>
            <Typography.Text>
              {selectedIds.length}건 선택 · 합계 <Money value={selectedSum} strong />
            </Typography.Text>
          </Flex>
        )}
      </Card>
    </>
  )
}
