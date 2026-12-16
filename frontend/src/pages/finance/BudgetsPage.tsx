import { ArrowRightOutlined, FundOutlined, PieChartOutlined, SwapOutlined, WalletOutlined, WarningOutlined } from '@ant-design/icons'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Alert, App, Button, Card, Col, DatePicker, Empty, Flex, Form, InputNumber, Modal, Progress, Row, Select, Table, Tooltip, Typography } from 'antd'
import type { TableProps } from 'antd'
import dayjs, { type Dayjs } from 'dayjs'
import { useState } from 'react'
import { budgetKeys, getBudgets, transferBudget } from '../../api/budgets'
import { ApiError } from '../../api/client'
import type { BudgetItem, BudgetTransferRequest } from '../../api/types'
import { colors } from '../../app/theme'
import { ErrorAlert } from '../../components/ErrorAlert'
import { Money } from '../../components/Money'
import { PageHeader } from '../../components/PageHeader'
import { StatCard } from '../../components/StatCard'
import { errorMessage, toFormFields } from '../../lib/errors'
import { formatMonth } from '../../lib/format'
import { useIdempotencyKey } from '../../lib/idempotency'

// 부서 예산(기획서 4장 BUD-01·02·03, 6장, API-BUD-001·002, DEC-41·43·46)
// - 예산액은 처음 배정액이라 바뀌지 않는다. 사용액은 결의 승인 때 늘고 카드 취소(반대 분개) 때 줄어든다.
// - 잔액은 승인(−)·반대 분개(+)·예산 이동(±)으로 바뀐다. 잔액보다 큰 결의는 승인되지 않는다(예산 통제).
// - 예산 이동 창이 열릴 때 멱등키를 만든다(두 번 눌러도 한 번만 옮겨짐).
// - 사용액은 예산 조회 응답의 usedAmount(#44). 옛 서버라 없으면 '-'로 두고 잔액만 보여 준다.

/** 잔액이 예산의 이 비율 아래면 '부족 주의' */
const LOW_RATIO = 0.1

export function BudgetsPage() {
  const [month, setMonth] = useState<Dayjs>(() => dayjs().subtract(1, 'month').startOf('month'))
  const ym = month.format('YYYY-MM')
  const [transferOpen, setTransferOpen] = useState<{ to?: string } | null>(null)

  const list = useQuery({ queryKey: budgetKeys.month(ym), queryFn: () => getBudgets(ym) })
  const items = list.data ?? []
  const hasUsed = items.some((b) => b.usedAmount !== undefined)
  const sum = (f: (b: BudgetItem) => number) => items.reduce((s, b) => s + f(b), 0)
  const totalBudget = sum((b) => b.budgetAmount)
  const totalUsed = sum((b) => b.usedAmount ?? 0)
  const totalBalance = sum((b) => b.balanceAmount)
  const low = items.filter((b) => b.balanceAmount < b.budgetAmount * LOW_RATIO)

  const columns: TableProps<BudgetItem>['columns'] = [
    {
      title: '부서',
      dataIndex: 'departmentName',
      render: (v: string, b) => (
        <div>
          <Typography.Text strong>{v}</Typography.Text>
          <div className="num" style={{ fontSize: 12, color: colors.muted }}>
            {b.departmentCode}
          </div>
        </div>
      ),
    },
    { title: '예산(배정액)', dataIndex: 'budgetAmount', align: 'right', render: (v: number) => <Money value={v} /> },
    {
      title: '사용액',
      key: 'used',
      align: 'right',
      render: (_, b) =>
        b.usedAmount === undefined ? (
          <Typography.Text type="secondary">-</Typography.Text>
        ) : (
          <Money value={b.usedAmount} />
        ),
    },
    {
      title: '잔액',
      dataIndex: 'balanceAmount',
      align: 'right',
      render: (v: number, b) => (
        <Money value={v} strong style={{ color: v < b.budgetAmount * LOW_RATIO ? colors.danger : undefined }} />
      ),
    },
    {
      title: '사용률',
      key: 'rate',
      width: 200,
      render: (_, b) => {
        // 배정액에는 예산 이동이 빠져 있어, 이동을 반영한 가용액(사용액 + 잔액)으로 나눈다
        const available = (b.usedAmount ?? 0) + b.balanceAmount
        if (b.usedAmount === undefined || available === 0) return <Typography.Text type="secondary">-</Typography.Text>
        const pct = Math.round((b.usedAmount / available) * 100)
        return (
          <Progress
            percent={Math.min(pct, 100)}
            format={() => `${pct}%`}
            size="small"
            status={b.balanceAmount < b.budgetAmount * LOW_RATIO ? 'exception' : 'normal'}
          />
        )
      },
    },
    {
      title: '',
      key: 'action',
      width: 130,
      align: 'right',
      render: (_, b) => (
        <Button size="small" icon={<SwapOutlined />} onClick={() => setTransferOpen({ to: b.departmentCode })}>
          여기로 옮기기
        </Button>
      ),
    },
  ]

  return (
    <>
      <PageHeader
        title="부서 예산"
        description="부서별 예산·사용액·잔액입니다. 잔액을 초과하는 결의는 승인되지 않습니다."
        extra={
          <Flex gap={8} wrap>
            <DatePicker
              picker="month"
              value={month}
              allowClear={false}
              format="YYYY년 M월"
              onChange={(v) => v && setMonth(v.startOf('month'))}
            />
            <Button type="primary" icon={<SwapOutlined />} disabled={items.length < 2} onClick={() => setTransferOpen({})}>
              예산 이동
            </Button>
          </Flex>
        }
      />

      <Row gutter={[16, 16]} style={{ marginBottom: 16 }}>
        <Col xs={24} sm={12} xl={6}>
          <StatCard label={`${formatMonth(ym)} 예산`} value={totalBudget.toLocaleString('ko-KR')} unit="원" icon={<FundOutlined />} tone="primary" hint={`${items.length}개 부서`} />
        </Col>
        <Col xs={24} sm={12} xl={6}>
          <StatCard
            label="사용액"
            value={hasUsed ? totalUsed.toLocaleString('ko-KR') : '-'}
            unit={hasUsed ? '원' : undefined}
            icon={<PieChartOutlined />}
            tone="violet"
            hint={hasUsed ? '결의 승인 때 차감, 카드 취소 때 복원' : '사용액 정보 없음'}
          />
        </Col>
        <Col xs={24} sm={12} xl={6}>
          <StatCard label="잔액" value={totalBalance.toLocaleString('ko-KR')} unit="원" icon={<WalletOutlined />} tone="success" />
        </Col>
        <Col xs={24} sm={12} xl={6}>
          <StatCard
            label="잔액 부족 주의"
            value={low.length}
            unit="개 부서"
            icon={<WarningOutlined />}
            tone={low.length ? 'danger' : 'neutral'}
            hint={`잔액이 예산의 ${LOW_RATIO * 100}% 미만`}
          />
        </Col>
      </Row>

      {low.length > 0 && (
        <Alert
          type="warning"
          showIcon
          style={{ marginBottom: 16 }}
          title={`${low.map((b) => b.departmentName).join(', ')} 잔액 부족 주의`}
          description="잔액이 부족하면 결의 승인이 거절됩니다. 필요 시 예산을 이동해 주세요."
          action={
            <Button size="small" onClick={() => setTransferOpen({ to: low[0].departmentCode })}>
              예산 옮기기
            </Button>
          }
        />
      )}

      <Card className="surface-card" styles={{ body: { padding: 0 } }}>
        {list.isError ? (
          <div style={{ padding: 20 }}>
            <ErrorAlert error={list.error} />
          </div>
        ) : (
          <Table<BudgetItem>
            rowKey="departmentCode"
            loading={list.isPending}
            dataSource={items}
            columns={columns}
            pagination={false}
            scroll={{ x: 820 }}
            rowClassName={(b) => (b.balanceAmount < b.budgetAmount * LOW_RATIO ? 'row-mismatch' : '')}
            summary={() =>
              items.length ? (
                <Table.Summary.Row>
                  <Table.Summary.Cell index={0}>
                    <b>합계</b>
                  </Table.Summary.Cell>
                  <Table.Summary.Cell index={1} align="right">
                    <Money value={totalBudget} strong />
                  </Table.Summary.Cell>
                  <Table.Summary.Cell index={2} align="right">
                    {hasUsed ? <Money value={totalUsed} strong /> : '-'}
                  </Table.Summary.Cell>
                  <Table.Summary.Cell index={3} align="right">
                    <Money value={totalBalance} strong />
                  </Table.Summary.Cell>
                  <Table.Summary.Cell index={4} colSpan={2} />
                </Table.Summary.Row>
              ) : null
            }
            locale={{ emptyText: <Empty description={`${formatMonth(ym)} 예산이 배정된 부서가 없습니다`} /> }}
          />
        )}
        <Typography.Paragraph type="secondary" style={{ fontSize: 12, margin: '12px 20px' }}>
          예산 이동은 잔액만 이동하며 배정액은 변경되지 않습니다.
        </Typography.Paragraph>
      </Card>

      {transferOpen && (
        <TransferModal month={ym} items={items} defaultTo={transferOpen.to} onClose={() => setTransferOpen(null)} />
      )}
    </>
  )
}

// ── 예산 이동 창(열릴 때 멱등키 생성, API-BUD-002) ──

function TransferModal({
  month,
  items,
  defaultTo,
  onClose,
}: {
  month: string
  items: BudgetItem[]
  defaultTo?: string
  onClose: () => void
}) {
  const { message } = App.useApp()
  const queryClient = useQueryClient()
  const idem = useIdempotencyKey()
  const [form] = Form.useForm<Omit<BudgetTransferRequest, 'month'>>()
  const from = Form.useWatch('fromDepartmentCode', form)
  const to = Form.useWatch('toDepartmentCode', form)
  const fromRow = items.find((b) => b.departmentCode === from)
  const toRow = items.find((b) => b.departmentCode === to)
  // 받는 부서를 정해 열었으면, 보내는 부서는 잔액이 가장 많은 다른 부서로 채워 둔다
  const initialFrom = defaultTo
    ? [...items].filter((b) => b.departmentCode !== defaultTo).sort((a, b) => b.balanceAmount - a.balanceAmount)[0]?.departmentCode
    : undefined

  const save = useMutation({
    mutationFn: (values: Omit<BudgetTransferRequest, 'month'>) => transferBudget({ ...values, month }, idem.key),
    onSuccess: (res, values) => {
      idem.settle()
      const name = (code: string) => items.find((b) => b.departmentCode === code)?.departmentName ?? code
      message.success(
        `${name(values.fromDepartmentCode)} → ${name(values.toDepartmentCode)} ${values.amount.toLocaleString('ko-KR')}원 이동 완료. ` +
          `잔액 ${res.fromBalanceAmount.toLocaleString('ko-KR')}원 / ${res.toBalanceAmount.toLocaleString('ko-KR')}원`,
      )
      queryClient.invalidateQueries({ queryKey: budgetKeys.all })
      onClose()
    },
    onError: (err) => {
      idem.settle(err)
      const fields = toFormFields(err)
      if (fields.length) form.setFields(fields as Parameters<typeof form.setFields>[0])
      // 잔액이 그새 바뀌었을 수 있으니 목록을 다시 받는다
      if (err instanceof ApiError && err.status === 409) queryClient.invalidateQueries({ queryKey: budgetKeys.all })
    },
  })

  const options = items.map((b) => ({
    value: b.departmentCode,
    label: `${b.departmentName} · 잔액 ${b.balanceAmount.toLocaleString('ko-KR')}원`,
  }))
  const amount = Form.useWatch('amount', form)

  return (
    <Modal
      open
      title={`${formatMonth(month)} 부서 간 예산 이동`}
      okText="옮기기"
      okButtonProps={{ icon: <SwapOutlined />, loading: save.isPending }}
      cancelText="취소"
      cancelButtonProps={{ disabled: save.isPending }}
      onOk={() => form.submit()}
      onCancel={onClose}
      mask={{ closable: !save.isPending }}
      closable={!save.isPending}
    >
      <Form
        form={form}
        layout="vertical"
        initialValues={{ toDepartmentCode: defaultTo, fromDepartmentCode: initialFrom }}
        onFinish={(values) => save.mutate(values)}
        onFieldsChange={() => save.reset()}
        style={{ marginTop: 12 }}
      >
        <Flex gap={12} align="flex-start">
          <Form.Item name="fromDepartmentCode" label="보내는 부서" rules={[{ required: true, message: '보내는 부서를 선택해 주세요.' }]} style={{ flex: 1 }}>
            <Select options={options.filter((o) => o.value !== to)} placeholder="부서 선택" />
          </Form.Item>
          <ArrowRightOutlined style={{ marginTop: 40, color: colors.muted }} />
          <Form.Item
            name="toDepartmentCode"
            label="받는 부서"
            rules={[{ required: true, message: '받는 부서를 선택해 주세요.' }]}
            style={{ flex: 1 }}
          >
            <Select options={options.filter((o) => o.value !== from)} placeholder="부서 선택" />
          </Form.Item>
        </Flex>
        <Form.Item
          name="amount"
          label="금액"
          rules={[
            { required: true, message: '옮길 금액을 입력해 주세요.' },
            { type: 'number', min: 1, message: '0보다 큰 금액을 입력해 주세요.' },
          ]}
          extra={fromRow ? `이동 가능 금액: ${fromRow.balanceAmount.toLocaleString('ko-KR')}원` : undefined}
        >
          <InputNumber<number>
            style={{ width: '100%' }}
            min={1}
            step={100_000}
            precision={0}
            formatter={(v) => (v ? Number(v).toLocaleString('ko-KR') : '')}
            parser={(v) => Number((v ?? '').replace(/[^\d]/g, ''))}
            suffix="원"
          />
        </Form.Item>
      </Form>
      {fromRow && toRow && amount ? (
        <Typography.Paragraph type="secondary" style={{ fontSize: 13 }}>
          옮긴 뒤 잔액: {fromRow.departmentName} {(fromRow.balanceAmount - amount).toLocaleString('ko-KR')}원 · {toRow.departmentName}{' '}
          {(toRow.balanceAmount + amount).toLocaleString('ko-KR')}원
        </Typography.Paragraph>
      ) : null}
      {save.error && !toFormFields(save.error).length ? (
        <Alert type="error" showIcon title={errorMessage(save.error)} />
      ) : null}
      <Tooltip title="같은 요청이 중복돼도 한 번만 이동됩니다">
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          배정액은 변경되지 않고 잔액만 이동합니다.
        </Typography.Text>
      </Tooltip>
    </Modal>
  )
}
