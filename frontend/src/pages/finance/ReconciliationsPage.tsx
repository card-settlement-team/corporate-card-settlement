import { CalendarOutlined, CheckCircleFilled, PlayCircleOutlined, WarningFilled } from '@ant-design/icons'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Alert, App, Button, Card, Col, DatePicker, Empty, Flex, Row, Segmented, Select, Skeleton, Table, Tag, Typography } from 'antd'
import type { TableProps } from 'antd'
import dayjs, { type Dayjs } from 'dayjs'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { getBankTransferRecon, getCardBillRecon, reconKeys, runBankTransferRecon } from '../../api/closings'
import { homeKeys } from '../../api/home'
import type { ReconItem, ReconResult } from '../../api/types'
import { colors } from '../../app/theme'
import { ErrorAlert } from '../../components/ErrorAlert'
import { Money } from '../../components/Money'
import { PageHeader } from '../../components/PageHeader'
import { StatusTag } from '../../components/StatusTag'
import { MISMATCH_REASON, TRANSACTION_TYPE, TRANSFER_STATUS } from '../../lib/codes'
import { errorMessage, isReconNotFound } from '../../lib/errors'
import { formatDateTime, formatMonth } from '../../lib/format'

// 대사 결과(기획서 6장, API-RCN-001·002·003)
// - 카드사 청구 대사: 월 마감 안에서 돈다. 1단계 카드사별 총액·건수(SUMMARY)로 확정을 판단하고,
//   불일치한 카드사는 2단계 건별(DETAIL)로 원인 거래를 보여 준다(DEC-04).
// - 은행 이체 대사: 이체일의 은행 기록과 우리 이체 기록을 비교한다. 결과는 기록만 하고 이체 상태를 바꾸지 않는다.

type Tab = 'card' | 'bank'

const resultTag = (matched: boolean) => (matched ? <Tag color="success">일치</Tag> : <Tag color="error">불일치</Tag>)


export function ReconciliationsPage() {
  const [params, setParams] = useSearchParams()
  const tab: Tab = params.get('tab') === 'bank' ? 'bank' : 'card'

  const setTab = (next: Tab) => {
    const p = new URLSearchParams(params)
    p.set('tab', next)
    setParams(p, { replace: true })
  }

  return (
    <>
      <PageHeader title="대사 결과" description="우리 기록을 카드사·은행 기록과 맞춰 보고, 다른 곳을 찾아요." />
      <Segmented<Tab>
        value={tab}
        onChange={setTab}
        style={{ marginBottom: 16 }}
        options={[
          { value: 'card', label: '카드사 청구 대사' },
          { value: 'bank', label: '은행 이체 대사' },
        ]}
      />
      {tab === 'card' ? <CardBillRecon /> : <BankTransferRecon />}
    </>
  )
}

function SummaryStats({ result, unit }: { result: ReconResult; unit: string }) {
  const diffSum = result.items
    .filter((i) => i.level === 'SUMMARY' || result.reconType === 'BANK_TRANSFER')
    .reduce((s, i) => s + Math.abs(i.differenceAmount ?? 0), 0)
  return (
    <Row gutter={[16, 16]} style={{ marginBottom: 16 }}>
      <Col xs={24} md={8}>
        <Card className="surface-card" styles={{ body: { padding: 18 } }}>
          <Typography.Text type="secondary">일치</Typography.Text>
          <div className="num" style={{ fontSize: 26, fontWeight: 700, color: colors.success }}>
            {result.matchCount}
            <span style={{ fontSize: 14, color: colors.muted, fontWeight: 500 }}> {unit}</span>
          </div>
        </Card>
      </Col>
      <Col xs={24} md={8}>
        <Card className="surface-card" styles={{ body: { padding: 18 } }}>
          <Typography.Text type="secondary">불일치</Typography.Text>
          <div className="num" style={{ fontSize: 26, fontWeight: 700, color: result.mismatchCount ? colors.danger : colors.ink }}>
            {result.mismatchCount}
            <span style={{ fontSize: 14, color: colors.muted, fontWeight: 500 }}> {unit}</span>
          </div>
        </Card>
      </Col>
      <Col xs={24} md={8}>
        <Card className="surface-card" styles={{ body: { padding: 18 } }}>
          <Typography.Text type="secondary">차이 금액 합계</Typography.Text>
          <div style={{ fontSize: 26, fontWeight: 700 }}>
            <Money value={diffSum} highlightNonZero />
          </div>
        </Card>
      </Col>
    </Row>
  )
}

// ── 카드사 청구 대사 ────────────────────────────────

function CardBillRecon() {
  const navigate = useNavigate()
  const [params, setParams] = useSearchParams()
  const month = params.get('month') ?? dayjs().subtract(1, 'month').format('YYYY-MM')
  const runNoParam = params.get('runNo')
  const runNo = runNoParam ? Number(runNoParam) : undefined

  const setQuery = (patch: Record<string, string | undefined>) => {
    const p = new URLSearchParams(params)
    Object.entries(patch).forEach(([k, v]) => (v ? p.set(k, v) : p.delete(k)))
    setParams(p, { replace: true })
  }

  const recon = useQuery({
    queryKey: reconKeys.cardBill(month, runNo),
    queryFn: () => getCardBillRecon(month, runNo),
  })
  // 회차 고르기용: 최근 회차 번호
  const latest = useQuery({
    queryKey: reconKeys.cardBill(month),
    queryFn: () => getCardBillRecon(month),
    enabled: runNo !== undefined,
  })
  const maxRun = (runNo === undefined ? recon.data?.runNo : latest.data?.runNo) ?? 0

  const summaryColumns: TableProps<ReconItem>['columns'] = [
    { title: '카드사', dataIndex: 'cardCompanyName' },
    { title: '우리 전표(미지급금)', dataIndex: 'expectedAmount', align: 'right', render: (v: number) => <Money value={v} /> },
    { title: '카드사 청구액', dataIndex: 'actualAmount', align: 'right', render: (v: number) => <Money value={v} /> },
    { title: '차이(청구 − 우리)', dataIndex: 'differenceAmount', align: 'right', render: (v: number) => <Money value={v} signed highlightNonZero /> },
    {
      title: '건수(우리 / 청구)',
      key: 'count',
      align: 'right',
      render: (_, r) => (
        <span className="num" style={{ color: r.expectedCount !== r.actualCount ? colors.danger : undefined }}>
          {r.expectedCount?.toLocaleString('ko-KR')} / {r.actualCount?.toLocaleString('ko-KR')}
        </span>
      ),
    },
    {
      title: '결과',
      key: 'result',
      align: 'center',
      render: (_, r) => (
        <Flex vertical align="center" gap={2}>
          {resultTag(r.matched)}
          {r.mismatchReason && <span style={{ fontSize: 12, color: colors.muted }}>{MISMATCH_REASON[r.mismatchReason]}</span>}
        </Flex>
      ),
    },
  ]

  const detailColumns: TableProps<ReconItem>['columns'] = [
    { title: '카드사', dataIndex: 'cardCompanyName' },
    { title: '승인번호', dataIndex: 'approvalNo', render: (v: string) => <span className="num">{v}</span> },
    { title: '구분', dataIndex: 'transactionType', render: (v: ReconItem['transactionType']) => <StatusTag codes={TRANSACTION_TYPE} value={v} /> },
    { title: '우리 기록', dataIndex: 'expectedAmount', align: 'right', render: (v: number | null) => <Money value={v} /> },
    { title: '카드사 청구', dataIndex: 'actualAmount', align: 'right', render: (v: number | null) => <Money value={v} /> },
    { title: '차이', dataIndex: 'differenceAmount', align: 'right', render: (v: number | null) => <Money value={v} signed highlightNonZero /> },
    { title: '사유', dataIndex: 'mismatchReason', render: (v: ReconItem['mismatchReason']) => (v ? MISMATCH_REASON[v] : '-') },
  ]

  return (
    <>
      <Card className="surface-card" styles={{ body: { padding: '14px 20px' } }} style={{ marginBottom: 16 }}>
        <Flex gap={12} align="center" wrap>
          <Typography.Text>마감월</Typography.Text>
          <DatePicker
            picker="month"
            allowClear={false}
            format="YYYY년 M월"
            value={dayjs(`${month}-01`)}
            disabledDate={(d) => d.isAfter(dayjs(), 'month')}
            onChange={(v: Dayjs | null) => v && setQuery({ month: v.format('YYYY-MM'), runNo: undefined })}
          />
          {maxRun > 1 && (
            <>
              <Typography.Text style={{ marginLeft: 8 }}>회차</Typography.Text>
              <Select
                style={{ width: 120 }}
                value={runNo ?? maxRun}
                onChange={(v) => setQuery({ runNo: v === maxRun ? undefined : String(v) })}
                options={Array.from({ length: maxRun }, (_, i) => ({
                  value: i + 1,
                  label: `${i + 1}회차${i + 1 === maxRun ? ' (최근)' : ''}`,
                }))}
              />
            </>
          )}
          {recon.data && (
            <Typography.Text type="secondary" style={{ marginLeft: 'auto', fontSize: 13 }}>
              {formatDateTime(recon.data.reconciledAt)} 대사
            </Typography.Text>
          )}
        </Flex>
      </Card>

      {recon.isPending ? (
        <Skeleton active paragraph={{ rows: 6 }} />
      ) : recon.isError ? (
        isReconNotFound(recon.error) ? (
          <Card className="surface-card">
            <Empty
              image={<CalendarOutlined style={{ fontSize: 40, color: '#d1d5db' }} />}
              description={`${formatMonth(month)}은 아직 청구 대사를 하지 않았어요. 월 마감을 실행하면 청구 대사도 함께 돌아요.`}
            >
              <Button type="primary" onClick={() => navigate('/finance/closings')}>
                월 마감으로
              </Button>
            </Empty>
          </Card>
        ) : (
          <ErrorAlert error={recon.error} />
        )
      ) : (
        <>
          {recon.data.mismatchCount === 0 ? (
            <Alert
              type="success"
              showIcon
              icon={<CheckCircleFilled />}
              style={{ marginBottom: 16 }}
              title={`${formatMonth(month)} ${recon.data.runNo}회차: 모든 카드사의 청구액이 우리 전표와 같아요.`}
            />
          ) : (
            <Alert
              type="error"
              showIcon
              icon={<WarningFilled />}
              style={{ marginBottom: 16 }}
              title={`${recon.data.mismatchCount}개 카드사의 청구액이 우리 전표와 달라요.`}
              description="아래 원인 거래를 확인하고 고친 뒤 월 마감을 다시 실행해 주세요."
              action={<Button onClick={() => navigate('/finance/closings')}>월 마감으로</Button>}
            />
          )}
          <SummaryStats result={recon.data} unit="개 카드사" />
          <Card className="surface-card" title="1단계 · 카드사별 총액·건수" styles={{ body: { padding: 0 } }}>
            <Table<ReconItem>
              rowKey={(r) => `${r.cardCompanyCode}`}
              pagination={false}
              dataSource={recon.data.items.filter((i) => i.level === 'SUMMARY')}
              columns={summaryColumns}
              rowClassName={(r) => (r.matched ? '' : 'row-mismatch')}
            />
          </Card>
          {recon.data.items.some((i) => i.level === 'DETAIL') && (
            <Card
              className="surface-card"
              title="2단계 · 원인 거래(건별 비교)"
              style={{ marginTop: 16 }}
              styles={{ body: { padding: 0 } }}
            >
              <Typography.Paragraph type="secondary" style={{ padding: '12px 20px 0', margin: 0, fontSize: 13 }}>
                불일치한 카드사만 카드사 청구 명세와 건별로 맞춰 본 결과예요.
              </Typography.Paragraph>
              <Table<ReconItem>
                rowKey={(r) => `${r.cardCompanyCode}-${r.approvalNo}-${r.transactionType}`}
                pagination={false}
                dataSource={recon.data.items.filter((i) => i.level === 'DETAIL')}
                columns={detailColumns}
              />
            </Card>
          )}
        </>
      )}
    </>
  )
}

// ── 은행 이체 대사 ──────────────────────────────────

function BankTransferRecon() {
  const { message } = App.useApp()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const [params, setParams] = useSearchParams()
  const date = params.get('date') ?? dayjs().format('YYYY-MM-DD')

  const recon = useQuery({
    queryKey: reconKeys.bank(date),
    queryFn: () => getBankTransferRecon(date),
  })

  const run = useMutation({
    mutationFn: () => runBankTransferRecon(date),
    onSuccess: (res) => {
      // 이체도 은행 내역도 없는 날은 서버가 저장하지 않고 runNo 0으로 답한다(DEC-35). 빈 화면 그대로 둔다
      if (res.runNo === 0) {
        message.info('이 날은 이체도 은행 내역도 없어서 대사할 것이 없어요.')
        return
      }
      queryClient.setQueryData(reconKeys.bank(date), res)
      queryClient.invalidateQueries({ queryKey: homeKeys.summary })
      message.success(`${res.runNo}회차 이체 대사를 마쳤어요. 일치 ${res.matchCount}건, 불일치 ${res.mismatchCount}건`)
    },
    onError: (err) => message.error(errorMessage(err)),
  })

  const columns: TableProps<ReconItem>['columns'] = [
    { title: '이체번호', dataIndex: 'transferNo', render: (v: string) => <span className="num">{v}</span> },
    { title: '카드사', dataIndex: 'cardCompanyName' },
    { title: '우리 금액', dataIndex: 'expectedAmount', align: 'right', render: (v: number) => <Money value={v} /> },
    { title: '은행 금액', dataIndex: 'actualAmount', align: 'right', render: (v: number) => <Money value={v} /> },
    { title: '차이', dataIndex: 'differenceAmount', align: 'right', render: (v: number) => <Money value={v} signed highlightNonZero /> },
    { title: '우리 상태', dataIndex: 'expectedStatus', render: (v: ReconItem['expectedStatus']) => <StatusTag codes={TRANSFER_STATUS} value={v} /> },
    { title: '은행 상태', dataIndex: 'actualStatus', render: (v: ReconItem['actualStatus']) => <StatusTag codes={TRANSFER_STATUS} value={v} /> },
    {
      title: '결과',
      key: 'result',
      align: 'center',
      render: (_, r) => (
        <Flex vertical align="center" gap={2}>
          {resultTag(r.matched)}
          {r.mismatchReason && <span style={{ fontSize: 12, color: colors.muted }}>{MISMATCH_REASON[r.mismatchReason]}</span>}
        </Flex>
      ),
    },
  ]

  const statusDiffManual = recon.data?.items.some((i) => i.mismatchReason === 'STATUS_DIFF')

  return (
    <>
      <Card className="surface-card" styles={{ body: { padding: '14px 20px' } }} style={{ marginBottom: 16 }}>
        <Flex gap={12} align="center" wrap>
          <Typography.Text>이체일</Typography.Text>
          <DatePicker
            allowClear={false}
            value={dayjs(date)}
            disabledDate={(d) => d.isAfter(dayjs(), 'day')}
            onChange={(v) => {
              if (!v) return
              const p = new URLSearchParams(params)
              p.set('date', v.format('YYYY-MM-DD'))
              setParams(p, { replace: true })
            }}
          />
          <Button type="primary" icon={<PlayCircleOutlined />} loading={run.isPending} onClick={() => run.mutate()}>
            {recon.data ? '다시 대사' : '이체 대사 실행'}
          </Button>
          <Typography.Text type="secondary" style={{ fontSize: 13 }}>
            매일 아침 자동으로도 돌아요. 시연에서는 바로 실행해요.
          </Typography.Text>
          {recon.data && (
            <Typography.Text type="secondary" style={{ marginLeft: 'auto', fontSize: 13 }}>
              {recon.data.runNo}회차 · {formatDateTime(recon.data.reconciledAt)}
            </Typography.Text>
          )}
        </Flex>
      </Card>

      {recon.isPending ? (
        <Skeleton active paragraph={{ rows: 5 }} />
      ) : recon.isError ? (
        isReconNotFound(recon.error) ? (
          <Card className="surface-card">
            <Empty description={`${date}의 이체 대사 결과가 없어요. [이체 대사 실행]을 누르면 은행 기록과 맞춰 봐요.`} />
          </Card>
        ) : (
          <ErrorAlert error={recon.error} />
        )
      ) : recon.data.items.length === 0 ? (
        <Card className="surface-card">
          <Empty description={`${date}에 우리가 보낸 이체가 없어요.`} />
        </Card>
      ) : (
        <>
          {statusDiffManual && (
            <Alert
              type="warning"
              showIcon
              style={{ marginBottom: 16 }}
              title="은행은 처리했는데 우리 기록은 아직 확정되지 않은 이체가 있어요."
              description="대사 결과는 기록만 하고 이체 상태를 바꾸지 않아요. 카드 대금 이체 화면에서 [다시 조회]로 확정해 주세요."
              action={<Button onClick={() => navigate('/finance/transfers')}>카드 대금 이체</Button>}
            />
          )}
          <SummaryStats result={recon.data} unit="건" />
          <Card className="surface-card" styles={{ body: { padding: 0 } }}>
            <Table<ReconItem> rowKey={(r) => r.transferNo ?? ''} pagination={false} dataSource={recon.data.items} columns={columns} />
          </Card>
        </>
      )}
    </>
  )
}
