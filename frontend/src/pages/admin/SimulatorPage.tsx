import {
  ApiOutlined,
  BankOutlined,
  CloudServerOutlined,
  CopyOutlined,
  CreditCardOutlined,
  DownloadOutlined,
  ExperimentOutlined,
  RollbackOutlined,
  StopOutlined,
  ThunderboltOutlined,
} from '@ant-design/icons'
import { useMutation, useQueries, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  Alert,
  App,
  Button,
  Card,
  Checkbox,
  Col,
  DatePicker,
  Empty,
  Flex,
  Form,
  Input,
  InputNumber,
  Radio,
  Row,
  Segmented,
  Select,
  Space,
  Table,
  Tag,
  Tooltip,
  Typography,
} from 'antd'
import dayjs, { type Dayjs } from 'dayjs'
import { useState, type ReactNode } from 'react'
import { cardKeys, collectCardTransactions, type CollectResult } from '../../api/cards'
import { homeKeys } from '../../api/home'
import {
  SIM_MODES,
  createSimTransaction,
  getSimCards,
  getSimErpJournals,
  getSimMode,
  getSimRecentApprovals,
  setSimMode,
  simKeys,
  type SimModeRequest,
  type SimServer,
} from '../../api/sim'
import { ApiError } from '../../api/client'
import { colors } from '../../app/theme'
import { ErrorAlert } from '../../components/ErrorAlert'
import { Money } from '../../components/Money'
import { PageHeader } from '../../components/PageHeader'
import { cardCompanyName } from '../../lib/codes'
import { errorMessage } from '../../lib/errors'
import { formatDateTime } from '../../lib/format'
import { POLL_FAST_MS } from '../../lib/polling'

// 외부 시스템 제어판(기획서 4장 SIM-01, 11장 발표 '사고가 나도 돈은 맞는다', 인터페이스 정의서 IF-SIM-001~004)
// 모의 카드사·은행·ERP의 동작을 바꿔 장애를 일부러 만들고, 시연용 카드 사용·취소를 발생시킨다.
// 모의 서버(/sim/**)를 바로 부른다. 배포 서버에서는 nginx 기본 인증으로 막혀 있다.
// 현재 모드는 3초마다 다시 읽는다(팀 합의: 제어판 화면 3초 폴링).

const SERVER_META: Record<SimServer, { title: string; icon: ReactNode }> = {
  card: { title: '모의 카드사', icon: <CreditCardOutlined /> },
  bank: { title: '모의 은행', icon: <BankOutlined /> },
  erp: { title: '모의 ERP', icon: <CloudServerOutlined /> },
}

interface LogEntry {
  at: string
  text: string
  tone: 'info' | 'success' | 'warning' | 'error'
}

/** 발표 장면 바로가기(기획서 11장) */
const SCENES: { key: string; label: string; description: string; icon: ReactNode; server: SimServer; body: SimModeRequest }[] = [
  {
    key: 'bank-no-response',
    label: '은행 무응답',
    description: '처리 중 → 재조회로 완료, 출금 1회',
    icon: <StopOutlined />,
    server: 'bank',
    body: { mode: 'NO_RESPONSE' },
  },
  {
    key: 'card-duplicate',
    label: '카드사 중복 전달',
    description: '같은 내역을 두 번 보내도 1건만 저장',
    icon: <CopyOutlined />,
    server: 'card',
    body: { mode: 'DUPLICATE' },
  },
  {
    key: 'card-wrong-bill',
    label: '청구액 틀리게',
    description: '모의카드사 A 청구액 +1,000원 → 마감 대사 불일치',
    icon: <ExperimentOutlined />,
    server: 'card',
    body: { mode: 'WRONG_BILL', cardCompanyCode: 'C01', diffAmount: 1000 },
  },
  {
    key: 'bank-record-diff',
    label: '은행 기록 어긋나게',
    description: '은행 일자별 내역 1원 변경 → 이체 대사 불일치',
    icon: <ApiOutlined />,
    server: 'bank',
    body: { mode: 'BANK_RECORD_DIFF' },
  },
]

export function SimulatorPage() {
  const { message } = App.useApp()
  const queryClient = useQueryClient()
  const [log, setLog] = useState<LogEntry[]>([])
  const addLog = (text: string, tone: LogEntry['tone'] = 'info') =>
    setLog((prev) => [{ at: dayjs().format('HH:mm:ss'), text, tone }, ...prev].slice(0, 30))

  const servers: SimServer[] = ['card', 'bank', 'erp']
  const modes = useQueries({
    queries: servers.map((s) => ({
      queryKey: simKeys.mode(s),
      queryFn: () => getSimMode(s),
      // 401(배포 서버 기본 인증 전)이면 다시 묻지 않는다. 모의 ERP를 안 띄운 경우(502)도 멈춘다.
      retry: (count: number, err: unknown) => !isAuthError(err) && s !== 'erp' && count < 3,
      refetchInterval: (q: { state: { status: string; error: unknown } }) =>
        isAuthError(q.state.error) || (s === 'erp' && q.state.status === 'error') ? false : POLL_FAST_MS,
    })),
  })

  const changeMode = useMutation({
    mutationFn: ({ server, body }: { server: SimServer; body: SimModeRequest }) => setSimMode(server, body),
    onSuccess: (res, { server }) => {
      queryClient.setQueryData(simKeys.mode(server), res)
      const label = SIM_MODES[server].find((m) => m.mode === res.mode)?.label ?? res.mode
      addLog(`${SERVER_META[server].title} → ${label}`, res.mode === 'NORMAL' ? 'success' : 'warning')
      message.success(`${SERVER_META[server].title} 모드: '${label}'`)
    },
    onError: (err, { server }) => {
      addLog(`${SERVER_META[server].title} 모드 변경 실패: ${errorMessage(err)}`, 'error')
      message.error(errorMessage(err))
    },
  })

  const resetAll = async () => {
    for (const s of servers.filter((_, i) => !modes[i].isError)) await changeMode.mutateAsync({ server: s, body: { mode: 'NORMAL' } }).catch(() => undefined)
  }

  const abnormal = modes.filter((m) => m.data && m.data.mode !== 'NORMAL').length

  return (
    <>
      <PageHeader
        title="외부 시스템 제어판"
        description="모의 카드사·은행·ERP 모드 전환과 시연용 카드 사용 발생"
        extra={
          <Button icon={<RollbackOutlined />} onClick={resetAll} disabled={abnormal === 0} loading={changeMode.isPending}>
            모두 정상으로
          </Button>
        }
      />
      <Alert
        type="warning"
        showIcon
        style={{ marginBottom: 16 }}
        title="시연·테스트 전용 화면입니다."
        description="실제 기관에는 없는 기능입니다. 배포 서버는 기본 인증 후 접근할 수 있습니다."
      />

      {/* 발표 장면 바로가기 */}
      <Card className="surface-card" title="발표 장면 바로가기" style={{ marginBottom: 16 }}>
        <Row gutter={[12, 12]}>
          {SCENES.map((scene) => {
            const current = modes[servers.indexOf(scene.server)].data?.mode
            const active = current === scene.body.mode
            return (
              <Col xs={24} sm={12} xl={6} key={scene.key}>
                <div
                  className="surface-card clickable"
                  onClick={() => changeMode.mutate({ server: scene.server, body: scene.body })}
                  style={{
                    borderRadius: 12,
                    padding: 16,
                    height: '100%',
                    background: active ? colors.warningSoft : '#fff',
                    borderColor: active ? colors.warning : undefined,
                  }}
                >
                  <Flex justify="space-between" align="center">
                    <Flex align="center" gap={8}>
                      <span style={{ color: active ? colors.warning : colors.primary, fontSize: 18 }}>{scene.icon}</span>
                      <Typography.Text strong>{scene.label}</Typography.Text>
                    </Flex>
                    {active && <Tag color="orange">켜짐</Tag>}
                  </Flex>
                  <Typography.Paragraph type="secondary" style={{ margin: '8px 0 0', fontSize: 13 }}>
                    {scene.description}
                  </Typography.Paragraph>
                </div>
              </Col>
            )
          })}
        </Row>
      </Card>

      {/* 서버별 모드 */}
      <Row gutter={[16, 16]}>
        {servers.map((server, i) => (
          <Col xs={24} xl={8} key={server}>
            <ModeCard
              server={server}
              query={modes[i]}
              saving={changeMode.isPending && changeMode.variables?.server === server}
              onApply={(body) => changeMode.mutate({ server, body })}
            />
          </Col>
        ))}
      </Row>

      {/* 모의 ERP 수신 전표(IF-SIM-005): ERP가 꺼져 있으면 숨긴다 */}
      {!modes[2].isError && modes[2].data && <ErpJournalsCard />}

      {/* 카드 사용·취소 발생 */}
      <Row gutter={[16, 16]} style={{ marginTop: 16 }}>
        <Col xs={24} xl={16}>
          <CardEventPanel
            cardMode={modes[0].data?.mode}
            onLog={addLog}
            onCollected={() => {
              queryClient.invalidateQueries({ queryKey: cardKeys.all })
              queryClient.invalidateQueries({ queryKey: homeKeys.summary })
            }}
          />
        </Col>
        <Col xs={24} xl={8}>
          <Card className="surface-card" title="이번 시연 기록" style={{ height: '100%' }}>
            {log.length === 0 ? (
              <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="모드 전환·카드 사용 발생 기록이 표시됩니다." />
            ) : (
              <Flex vertical gap={8} style={{ maxHeight: 420, overflow: 'auto' }}>
                {log.map((l, idx) => (
                  <Flex key={`${l.at}-${idx}`} gap={8} align="baseline">
                    <span className="num" style={{ fontSize: 12, color: colors.muted, flexShrink: 0 }}>
                      {l.at}
                    </span>
                    <span
                      style={{
                        fontSize: 13,
                        color:
                          l.tone === 'error'
                            ? colors.danger
                            : l.tone === 'warning'
                              ? colors.warning
                              : l.tone === 'success'
                                ? colors.success
                                : colors.ink,
                      }}
                    >
                      {l.text}
                    </span>
                  </Flex>
                ))}
              </Flex>
            )}
          </Card>
        </Col>
      </Row>
    </>
  )
}

// ── 서버 한 곳의 모드 ──────────────────────────────

// ── 모의 ERP가 받은 전표(IF-SIM-005, DEC-44) ─────────
// 기획서 11장 증명: ERP 장애 동안 아웃박스가 같은 전표를 여러 번 보내도 ERP에는 한 건만 저장된다.

function ErpJournalsCard() {
  const journals = useQuery({
    queryKey: simKeys.erpJournals,
    queryFn: () => getSimErpJournals(),
    refetchInterval: (q) => (q.state.status === 'error' ? false : POLL_FAST_MS),
    retry: false,
  })
  const items = journals.data ?? []
  const resent = items.filter((j) => j.requestCount > 1).length
  return (
    <Card
      className="surface-card"
      style={{ marginTop: 16 }}
      title={
        <Flex align="center" gap={8}>
          <CloudServerOutlined style={{ color: colors.primary }} /> 모의 ERP가 받은 전표
        </Flex>
      }
      extra={
        <Typography.Text type="secondary" style={{ fontSize: 13 }}>
          저장 {items.length}건{resent ? ` · 재전송을 받은 전표 ${resent}건` : ''}
        </Typography.Text>
      }
      styles={{ body: { padding: 0 } }}
    >
      {journals.isError ? (
        <div style={{ padding: 16 }}>
          <ErrorAlert error={journals.error} />
        </div>
      ) : (
        <Table
          size="small"
          rowKey="entryNo"
          loading={journals.isPending}
          dataSource={items}
          pagination={{ pageSize: 5, hideOnSinglePage: true, showSizeChanger: false }}
          columns={[
            { title: '전표번호', dataIndex: 'entryNo', render: (v: string) => <span className="num">{v}</span> },
            { title: '구분', dataIndex: 'entryType', width: 100, render: (v: string) => (v === 'REVERSAL' ? <Tag color="purple">반대 분개</Tag> : <Tag>일반</Tag>) },
            { title: '처음 받은 시각', dataIndex: 'receivedAt', width: 170, render: (v: string) => <span className="num">{formatDateTime(v)}</span> },
            {
              title: '받은 요청',
              dataIndex: 'requestCount',
              width: 200,
              align: 'right',
              render: (v: number) =>
                v > 1 ? (
                  <Tooltip title="같은 전표번호 재수신 · 1건만 저장(멱등)">
                    <Tag color="gold">{v}번 받음 · 저장 1건</Tag>
                  </Tooltip>
                ) : (
                  <span className="num">1번</span>
                ),
            },
          ]}
          locale={{ emptyText: <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="수신한 전표가 없습니다." /> }}
        />
      )}
    </Card>
  )
}

function ModeCard({
  server,
  query,
  saving,
  onApply,
}: {
  server: SimServer
  query: { data?: { mode: string; delayMillis: number | null; changedAt: string }; isPending: boolean; isError: boolean; error: unknown }
  saving: boolean
  onApply: (body: SimModeRequest) => void
}) {
  const meta = SERVER_META[server]
  const current = query.data?.mode
  // 고르는 중이 아니면 서버의 현재 모드를 그대로 보여 준다(발표 장면 바로가기로 바뀌어도 맞춰짐)
  const [draft, setDraft] = useState<string | undefined>()
  const selected = draft ?? current
  const setSelected = setDraft
  const [delayMillis, setDelayMillis] = useState(5000)
  const [cardCompanyCode, setCardCompanyCode] = useState('C01')
  const [diffAmount, setDiffAmount] = useState(1000)
  const [transferNo, setTransferNo] = useState('')
  const apply = (body: SimModeRequest) => {
    onApply(body)
    setDraft(undefined)
  }

  const body: SimModeRequest = { mode: selected ?? 'NORMAL' }
  if (selected === 'DELAY') body.delayMillis = delayMillis
  if (selected === 'WRONG_BILL') Object.assign(body, { cardCompanyCode, diffAmount })
  if (selected === 'BANK_RECORD_DIFF' && transferNo.trim()) body.transferNo = transferNo.trim()
  const dirty = selected !== current || ['DELAY', 'WRONG_BILL', 'BANK_RECORD_DIFF'].includes(selected ?? '')

  const currentLabel = SIM_MODES[server].find((m) => m.mode === current)?.label

  return (
    <Card
      className="surface-card"
      style={{ height: '100%', borderColor: current && current !== 'NORMAL' ? colors.warning : undefined }}
      title={
        <Flex align="center" gap={8}>
          <span style={{ color: colors.primary }}>{meta.icon}</span>
          {meta.title}
        </Flex>
      }
      extra={current ? <Tag color={current === 'NORMAL' ? 'success' : 'orange'}>{currentLabel ?? current}</Tag> : null}
    >
      {query.isError && isAuthError(query.error) ? (
        <Alert type="warning" showIcon title="인증이 필요합니다" description="제어판 인증(아이디·비밀번호) 후 새로 고침해 주세요." />
      ) : query.isError && server === 'erp' ? (
        <Alert type="info" showIcon title="모의 ERP에 연결되지 않습니다" description="모의 ERP 서버가 꺼져 있습니다." />
      ) : query.isError ? (
        <ErrorAlert error={query.error} />
      ) : (
        <>
          <Radio.Group value={selected} onChange={(e) => setSelected(e.target.value)} style={{ width: '100%' }}>
            <Flex vertical gap={10}>
              {SIM_MODES[server].map((m) => (
                <Radio key={m.mode} value={m.mode}>
                  <div>
                    <Typography.Text strong>{m.label}</Typography.Text>
                    <div style={{ fontSize: 12, color: colors.muted }}>{m.description}</div>
                  </div>
                </Radio>
              ))}
            </Flex>
          </Radio.Group>

          {selected === 'DELAY' && (
            <Form layout="vertical" style={{ marginTop: 12 }}>
              <Form.Item label="응답 지연(밀리초)" style={{ marginBottom: 0 }}>
                <InputNumber min={0} step={1000} value={delayMillis} onChange={(v) => setDelayMillis(v ?? 5000)} style={{ width: '100%' }} />
              </Form.Item>
            </Form>
          )}
          {selected === 'WRONG_BILL' && (
            <Form layout="vertical" style={{ marginTop: 12 }}>
              <Row gutter={8}>
                <Col span={12}>
                  <Form.Item label="대상 카드사" style={{ marginBottom: 0 }}>
                    <Select
                      value={cardCompanyCode}
                      onChange={setCardCompanyCode}
                      options={['C01', 'C02'].map((c) => ({ value: c, label: cardCompanyName(c) }))}
                    />
                  </Form.Item>
                </Col>
                <Col span={12}>
                  <Form.Item label="차이 금액" style={{ marginBottom: 0 }}>
                    <InputNumber value={diffAmount} onChange={(v) => setDiffAmount(v ?? 1000)} suffix="원" style={{ width: '100%' }} />
                  </Form.Item>
                </Col>
              </Row>
            </Form>
          )}
          {selected === 'BANK_RECORD_DIFF' && (
            <Form layout="vertical" style={{ marginTop: 12 }}>
              <Form.Item label="대상 이체번호(비우면 첫 이체)" style={{ marginBottom: 0 }}>
                <Input value={transferNo} onChange={(e) => setTransferNo(e.target.value)} placeholder="PT20261208000001" />
              </Form.Item>
            </Form>
          )}

          <Flex justify="space-between" align="center" style={{ marginTop: 16 }}>
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              {query.data ? `바꾼 시각 ${formatDateTime(query.data.changedAt)}` : ''}
            </Typography.Text>
            <Button type="primary" disabled={!dirty || !selected} loading={saving} onClick={() => apply(body)}>
              적용
            </Button>
          </Flex>
        </>
      )}
    </Card>
  )
}

// ── 카드 사용·취소 발생 ────────────────────────────

const MERCHANT_PRESETS: { name: string; amount: number }[] = [
  { name: '한식당 다온', amount: 33000 },
  { name: '카페 온더코너', amount: 12500 },
  { name: 'KTX 코레일', amount: 59800 },
  { name: 'GS칼텍스 역삼주유소', amount: 70000 },
]

type WhenMode = 'NOW' | 'LAST_MONTH' | 'CUSTOM'

/**
 * 사용 일시. 월 마감은 지난달까지만 할 수 있어서(이번 달은 409), 마감·이체까지 이어 보이려면 지난달로 만든다.
 * 지난달은 오늘과 같은 날짜(그 달에 없으면 말일)·같은 시각.
 */
/** 배포 서버 /sim/** 기본 인증 전(401) */
function isAuthError(err: unknown): boolean {
  return err instanceof ApiError && err.status === 401
}

function resolveWhen(mode: WhenMode, custom: Dayjs | null): Dayjs | null {
  const now = dayjs()
  if (mode === 'NOW') return null
  if (mode === 'LAST_MONTH') {
    const last = now.subtract(1, 'month')
    return last.date(Math.min(now.date(), last.daysInMonth()))
  }
  return custom
}

function CardEventPanel({
  cardMode,
  onLog,
  onCollected,
}: {
  cardMode?: string
  onLog: (text: string, tone?: LogEntry['tone']) => void
  onCollected: () => void
}) {
  const { message } = App.useApp()
  const queryClient = useQueryClient()
  const cards = useQuery({ queryKey: simKeys.cards, queryFn: getSimCards, retry: (n, err) => !isAuthError(err) && n < 3 })
  const [cardRefNo, setCardRefNo] = useState<string>()
  const [merchantName, setMerchantName] = useState(MERCHANT_PRESETS[0].name)
  const [amount, setAmount] = useState<number | null>(MERCHANT_PRESETS[0].amount)
  const [cancelApprovalNo, setCancelApprovalNo] = useState<string>()
  const [autoCollect, setAutoCollect] = useState(true)
  const [whenMode, setWhenMode] = useState<WhenMode>('LAST_MONTH')
  const [customWhen, setCustomWhen] = useState<Dayjs | null>(() => dayjs().subtract(1, 'month').hour(12).minute(0).second(0))
  const when = resolveWhen(whenMode, customWhen)
  const [lastCollect, setLastCollect] = useState<CollectResult | null>(null)

  const selectedCard = cardRefNo ?? cards.data?.[0]?.cardRefNo
  const approvals = useQuery({
    queryKey: simKeys.approvals(selectedCard),
    queryFn: () => getSimRecentApprovals(selectedCard, 10),
    enabled: !!selectedCard,
    retry: (n, err) => !isAuthError(err) && n < 3,
  })

  const collect = useMutation({
    mutationFn: collectCardTransactions,
    onSuccess: (res) => {
      setLastCollect(res)
      onLog(
        `즉시 수신: 받은 ${res.receivedCount}건 · 새로 저장 ${res.savedCount}건 · 중복 건너뜀 ${res.duplicateCount}건`,
        res.duplicateCount > 0 && cardMode === 'DUPLICATE' ? 'warning' : 'success',
      )
      onCollected()
    },
    onError: (err) => {
      onLog(`즉시 수신 실패: ${errorMessage(err)}`, 'error')
      message.error(errorMessage(err))
    },
  })

  const create = useMutation({
    mutationFn: createSimTransaction,
    onSuccess: (item) => {
      const card = cards.data?.find((c) => c.cardRefNo === item.cardRefNo)
      const at = dayjs(item.transactedAt)
      onLog(
        `${item.transactionType === 'CANCEL' ? '취소' : '카드 사용'} 발생: ${card?.holderName ?? ''} •••• ${item.cardNoLast4} · ${item.merchantName} · ${item.totalAmount.toLocaleString('ko-KR')}원 · ${at.format('MM/DD HH:mm')}${at.isSame(dayjs(), 'month') ? '' : ` (${at.format('M')}월)`} (승인번호 ${item.approvalNo})`,
      )
      queryClient.invalidateQueries({ queryKey: ['sim', 'approvals'] })
      setCancelApprovalNo(undefined)
      if (autoCollect) collect.mutate()
      else message.success('모의 카드사에 내역이 생성되었습니다. [즉시 수신]으로 가져올 수 있습니다.')
    },
    onError: (err) => {
      onLog(`발생 실패: ${errorMessage(err)}`, 'error')
      message.error(errorMessage(err))
    },
  })

  const cardOptions = (cards.data ?? []).map((c) => ({
    value: c.cardRefNo,
    label: `${c.holderName} · ${cardCompanyName(c.cardCompanyCode)} •••• ${c.cardNoLast4}`,
  }))

  return (
    <Card
      className="surface-card"
      title="카드 사용 발생"
      extra={
        <Space>
          {cardMode === 'DUPLICATE' && <Tag color="orange">카드사 중복 전달 켜짐</Tag>}
          <Button icon={<DownloadOutlined />} loading={collect.isPending} onClick={() => collect.mutate()}>
            즉시 수신
          </Button>
        </Space>
      }
    >
      {cards.isError && isAuthError(cards.error) ? (
        <Alert type="warning" showIcon title="인증이 필요합니다" description="제어판 인증(아이디·비밀번호) 후 새로 고침해 주세요." />
      ) : cards.isError ? (
        <ErrorAlert error={cards.error} />
      ) : (
        <>
          <Typography.Paragraph type="secondary" style={{ fontSize: 13 }}>
            모의 카드사에 카드 사용 내역을 생성합니다. 수신은 5분 주기이며 [즉시 수신]으로 바로 가져올 수 있습니다.
          </Typography.Paragraph>
          <Form layout="vertical">
            <Form.Item label="카드">
              <Select value={selectedCard} onChange={setCardRefNo} options={cardOptions} loading={cards.isPending} />
            </Form.Item>

            <Row gutter={16}>
              <Col xs={24} md={12}>
                <Typography.Text strong>승인(카드 사용)</Typography.Text>
                <Flex gap={6} wrap style={{ margin: '8px 0' }}>
                  {MERCHANT_PRESETS.map((p) => (
                    <Tag.CheckableTag
                      key={p.name}
                      checked={merchantName === p.name && amount === p.amount}
                      onChange={() => {
                        setMerchantName(p.name)
                        setAmount(p.amount)
                      }}
                      style={{ border: `1px solid ${colors.border}`, marginInlineEnd: 0 }}
                    >
                      {p.name}
                    </Tag.CheckableTag>
                  ))}
                </Flex>
                <Form.Item label="가맹점" style={{ marginBottom: 12 }}>
                  <Input value={merchantName} onChange={(e) => setMerchantName(e.target.value)} />
                </Form.Item>
                <Form.Item
                  label="사용 일시"
                  style={{ marginBottom: 12 }}
                  extra={
                    `${(when ?? dayjs()).format('M')}월 귀속 내역으로 생성됩니다` +
                    (when ? '' : ' (이번 달은 월 종료 후 마감 가능)')
                  }
                >
                  <Flex gap={8} wrap>
                    <Segmented<WhenMode>
                      value={whenMode}
                      onChange={setWhenMode}
                      options={[
                        { value: 'NOW', label: `지금 (${dayjs().format('M/D')})` },
                        { value: 'LAST_MONTH', label: `지난달 (${resolveWhen('LAST_MONTH', null)!.format('M/D')})` },
                        { value: 'CUSTOM', label: '직접 고르기' },
                      ]}
                    />
                    {whenMode === 'CUSTOM' && (
                      <DatePicker
                        showTime={{ format: 'HH:mm' }}
                        format="YYYY-MM-DD HH:mm"
                        value={customWhen}
                        onChange={setCustomWhen}
                        allowClear={false}
                        disabledDate={(d) => d.isAfter(dayjs(), 'day')}
                      />
                    )}
                  </Flex>
                </Form.Item>
                <Form.Item label="금액(부가세는 1/11로 계산)" style={{ marginBottom: 12 }}>
                  <InputNumber
                    value={amount}
                    onChange={setAmount}
                    min={1}
                    step={1000}
                    suffix="원"
                    style={{ width: '100%' }}
                    formatter={(v) => `${v}`.replace(/\B(?=(\d{3})+(?!\d))/g, ',')}
                    parser={(v) => Number((v ?? '').replace(/,/g, ''))}
                  />
                </Form.Item>
                <Button
                  type="primary"
                  icon={<ThunderboltOutlined />}
                  block
                  disabled={!selectedCard || !amount || (whenMode === 'CUSTOM' && (!customWhen || customWhen.isAfter(dayjs())))}
                  loading={create.isPending && create.variables?.transactionType === 'APPROVAL'}
                  onClick={() =>
                    create.mutate({
                      cardRefNo: selectedCard!,
                      transactionType: 'APPROVAL',
                      totalAmount: amount!,
                      merchantName,
                      ...(when ? { transactedAt: when.format('YYYY-MM-DDTHH:mm:ssZ') } : {}),
                    })
                  }
                >
                  카드 사용 발생
                </Button>
              </Col>
              <Col xs={24} md={12}>
                <Typography.Text strong>취소</Typography.Text>
                <Form.Item label="취소할 최근 승인" style={{ margin: '8px 0 12px' }}>
                  <Select
                    value={cancelApprovalNo}
                    onChange={setCancelApprovalNo}
                    placeholder="승인 내역 선택"
                    loading={approvals.isPending}
                    notFoundContent="취소할 승인 내역이 없습니다"
                    options={(approvals.data ?? []).map((a) => ({
                      value: a.approvalNo,
                      label: `${dayjs(a.transactedAt).format('MM/DD HH:mm')} · ${a.merchantName} · ${a.totalAmount.toLocaleString('ko-KR')}원`,
                    }))}
                  />
                </Form.Item>
                <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
                  결재 전 내역이 취소되면 승인이 거절되고, 전표가 있으면 반대 분개가 생성됩니다.
                </Typography.Paragraph>
                <Button
                  danger
                  block
                  disabled={!selectedCard || !cancelApprovalNo}
                  loading={create.isPending && create.variables?.transactionType === 'CANCEL'}
                  onClick={() =>
                    create.mutate({ cardRefNo: selectedCard!, transactionType: 'CANCEL', approvalNo: cancelApprovalNo })
                  }
                >
                  취소 발생
                </Button>
              </Col>
            </Row>
            <Checkbox checked={autoCollect} onChange={(e) => setAutoCollect(e.target.checked)} style={{ marginTop: 16 }}>
              발생시키고 바로 우리 쪽으로 수신하기
            </Checkbox>
          </Form>

          {lastCollect && (
            <Alert
              style={{ marginTop: 16 }}
              // 수신은 빠짐이 없게 앞 구간과 겹쳐 다시 묻기 때문에 평소에도 '이미 받은 내역'이 섞여 온다.
              // 경고색은 카드사 중복 전달 모드일 때만 쓴다(시연 장면과 평소를 구분).
              type={lastCollect.duplicateCount > 0 && cardMode === 'DUPLICATE' ? 'warning' : 'success'}
              showIcon
              title={
                <span>
                  카드사에서 <b>{lastCollect.receivedCount}건</b>을 받아 <b>{lastCollect.savedCount}건</b>을 새로 저장했습니다.
                  {lastCollect.duplicateCount > 0 &&
                    (cardMode === 'DUPLICATE'
                      ? ` 같은 내역 ${lastCollect.duplicateCount}건 제외.`
                      : ` 이미 받은 ${lastCollect.duplicateCount}건 제외.`)}
                </span>
              }
              description={
                lastCollect.duplicateCount > 0 && cardMode === 'DUPLICATE'
                  ? '(카드사, 승인번호, 승인·취소 구분)이 같으면 1건만 저장됩니다.'
                  : `조회 구간 ${formatDateTime(lastCollect.requestedFrom)} ~ ${formatDateTime(lastCollect.requestedTo)}`
              }
            />
          )}
          {amount ? (
            <Typography.Text type="secondary" style={{ display: 'block', marginTop: 8, fontSize: 12 }}>
              공급가 <Money value={amount - Math.floor(amount / 11)} /> · 부가세 <Money value={Math.floor(amount / 11)} />
            </Typography.Text>
          ) : null}
        </>
      )}
    </Card>
  )
}
