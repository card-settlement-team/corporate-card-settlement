import {
  BankOutlined,
  CheckCircleFilled,
  ClockCircleOutlined,
  ExclamationCircleFilled,
  HistoryOutlined,
  ReloadOutlined,
  SafetyCertificateOutlined,
  SendOutlined,
  SyncOutlined,
  UserOutlined,
} from '@ant-design/icons'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  Alert,
  App,
  Button,
  Card,
  Col,
  DatePicker,
  Descriptions,
  Drawer,
  Empty,
  Flex,
  Modal,
  Progress,
  Row,
  Skeleton,
  Table,
  Timeline,
  Tooltip,
  Typography,
} from 'antd'
import dayjs, { type Dayjs } from 'dayjs'
import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { ApiError } from '../../api/client'
import { homeKeys } from '../../api/home'
import { reconKeys } from '../../api/closings'
import {
  approveTransfer,
  getTransfer,
  getTransferPreview,
  getTransfers,
  inquireTransfer,
  registerTransfer,
  transferKeys,
} from '../../api/transfers'
import type { Transfer, TransferList, TransferPreview } from '../../api/types'
import { colors } from '../../app/theme'
import { useSession } from '../../auth/session'
import { ErrorAlert } from '../../components/ErrorAlert'
import { Money } from '../../components/Money'
import { PageHeader } from '../../components/PageHeader'
import { StatCard } from '../../components/StatCard'
import { StatusTag } from '../../components/StatusTag'
import { TRANSFER_EVENT, TRANSFER_STATUS } from '../../lib/codes'
import { errorMessage } from '../../lib/errors'
import { formatDateTime, formatDateTimeSec, formatMonth } from '../../lib/format'
import { useIdempotencyKey } from '../../lib/idempotency'
import { POLL_FAST_MS, POLL_SLOW_MS } from '../../lib/polling'

// 카드 대금 이체(기획서 3장, 5.4, API-PAY-001~006)
// - 마감이 확정된 달만 이체. 금액은 확정 때 받은 카드사 청구 총액이고 서버가 다시 계산한다(DEC-22).
// - 이체 2인 승인(DEC-45): [이체 등록]은 '승인 대기'(PENDING)로 만들기만 하고, 등록자가 아닌 재무 담당자가
//   [승인]해야 은행으로 나간다. 승인 버튼은 응답의 approvable이 true일 때만 보인다.
//   V9 전 서버는 approvable을 보내지 않고 등록 즉시 은행에 요청하므로, 버튼이 숨겨진 채 예전처럼 동작한다.
// - 확인 창이 열릴 때 멱등키를 만든다. 같은 요청을 다시 보내도 한 번만 처리된다.
// - 은행 응답이 늦으면 실패가 아니라 '처리 중'. 서버가 같은 이체번호로 재조회하고,
//   5회 안에 확정 못 하면 '수동 확인 필요'. 화면 조치는 [다시 조회]뿐이고 [다시 이체]는 없다(이중 지급 방지).
// - 처리 중인 이체가 있으면 3초마다 목록을 조회한다.

const MAX_INQUIRY = 5

/** 1초마다 바뀌는 현재 시각(재조회까지 남은 시간 표시용). active일 때만 돈다 */
function useNow(active: boolean) {
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    if (!active) return
    const id = setInterval(() => setNow(Date.now()), 1000)
    return () => clearInterval(id)
  }, [active])
  return now
}

export function TransfersPage() {
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const [month, setMonth] = useState<Dayjs>(() => dayjs().subtract(1, 'month').startOf('month'))
  const ym = month.format('YYYY-MM')
  const [confirmOpen, setConfirmOpen] = useState(false)
  const [detailNo, setDetailNo] = useState<string | null>(null)

  const list = useQuery({
    queryKey: transferKeys.list(ym),
    queryFn: () => getTransfers(ym),
    // 처리 중이면 3초, 승인 대기만 있으면 다른 담당자의 승인을 보려고 30초(팀 합의 11/27의 두 주기)
    refetchInterval: (q) => {
      const d = q.state.data as TransferList | undefined
      if (!d) return false
      if (d.processingCount > 0) return POLL_FAST_MS
      return d.items.some((t) => t.status === 'PENDING') ? POLL_SLOW_MS : false
    },
  })
  const preview = useQuery({
    queryKey: transferKeys.preview(ym),
    queryFn: () => getTransferPreview(ym),
    retry: false,
  })

  const items = list.data?.items ?? []
  const hasTransfers = items.length > 0
  const notConfirmed = preview.error instanceof ApiError && preview.error.code === 'CLOSING_NOT_CONFIRMED'
  const now = useNow(items.some((t) => t.status === 'PROCESSING'))

  const refresh = () => {
    queryClient.invalidateQueries({ queryKey: transferKeys.all })
    queryClient.invalidateQueries({ queryKey: homeKeys.summary })
    queryClient.invalidateQueries({ queryKey: reconKeys.all })
  }

  const total = items.reduce((s, t) => s + t.amount, 0)
  const doneCount = items.filter((t) => t.status === 'DONE').length
  const pending = items.filter((t) => t.status === 'PENDING')
  const processingCount = list.data?.processingCount ?? 0
  const manualCount = items.filter((t) => t.status === 'MANUAL_CHECK').length

  return (
    <>
      <PageHeader
        title="카드 대금 이체"
        description="마감이 확정된 달의 카드 대금을 등록하고, 다른 재무 담당자가 승인하면 카드사 계좌로 보내요."
        extra={
          <DatePicker
            picker="month"
            value={month}
            allowClear={false}
            format="YYYY년 M월 청구분"
            onChange={(v) => v && setMonth(v.startOf('month'))}
            disabledDate={(d) => d.isAfter(dayjs(), 'month')}
          />
        }
      />

      {list.isPending || preview.isPending ? (
        <Skeleton active paragraph={{ rows: 6 }} />
      ) : list.isError ? (
        <ErrorAlert error={list.error} />
      ) : !hasTransfers ? (
        notConfirmed ? (
          <Card className="surface-card">
            <Empty
              image={<ClockCircleOutlined style={{ fontSize: 40, color: '#d1d5db' }} />}
              description={`${formatMonth(ym)} 마감이 아직 확정되지 않았어요. 마감이 확정된 달만 이체할 수 있어요.`}
            >
              <Button type="primary" onClick={() => navigate('/finance/closings')}>
                월 마감으로
              </Button>
            </Empty>
          </Card>
        ) : preview.isError ? (
          <ErrorAlert error={preview.error} />
        ) : (
          <PreviewCard preview={preview.data} onExecute={() => setConfirmOpen(true)} />
        )
      ) : (
        <>
          <Row gutter={[16, 16]}>
            <Col xs={24} sm={12} xl={6}>
              <StatCard
                label={`${formatMonth(ym)} 이체 합계`}
                value={total.toLocaleString('ko-KR')}
                unit="원"
                icon={<BankOutlined />}
                tone="primary"
                hint={`완료 ${doneCount} / ${items.length}건`}
              />
            </Col>
            <Col xs={24} sm={12} xl={6}>
              <StatCard
                label="승인 대기"
                value={pending.length}
                unit="건"
                icon={<SafetyCertificateOutlined />}
                tone={pending.length ? 'warning' : 'neutral'}
                hint={pending.length ? '다른 재무 담당자가 승인해야 나가요' : undefined}
              />
            </Col>
            <Col xs={24} sm={12} xl={6}>
              <StatCard
                label="처리 중"
                value={processingCount}
                unit="건"
                icon={<SyncOutlined spin={processingCount > 0} />}
                tone={processingCount ? 'warning' : 'neutral'}
                hint={processingCount ? '3초마다 새로 고쳐요' : undefined}
              />
            </Col>
            <Col xs={24} sm={12} xl={6}>
              <StatCard
                label="수동 확인 필요"
                value={manualCount}
                unit="건"
                icon={<ExclamationCircleFilled />}
                tone={manualCount ? 'danger' : 'neutral'}
              />
            </Col>
          </Row>

          {pending.length > 0 && <PendingNotice pending={pending} />}

          <Flex vertical gap={12} style={{ marginTop: 16 }}>
            {items.map((t) => (
              <TransferCard key={t.transferNo} transfer={t} now={now} onOpen={() => setDetailNo(t.transferNo)} onChanged={refresh} />
            ))}
          </Flex>

          {doneCount === items.length && (
            <Alert
              style={{ marginTop: 16 }}
              type="success"
              showIcon
              title="모든 카드사에 대금 이체를 마쳤어요."
              description="다음 날 은행 이체 내역과 맞춰 보는 이체 대사로 최종 확인해요."
              action={
                <Button onClick={() => navigate(`/finance/reconciliations?tab=bank&date=${items[0].requestedAt?.slice(0, 10)}`)}>
                  이체 대사
                </Button>
              }
            />
          )}
        </>
      )}

      {confirmOpen && preview.data && (
        <RegisterModal
          preview={preview.data}
          onClose={() => setConfirmOpen(false)}
          onFinished={() => {
            setConfirmOpen(false)
            refresh()
          }}
        />
      )}

      <TransferDrawer transferNo={detailNo} onClose={() => setDetailNo(null)} />
    </>
  )
}

// ── 이체 전: 미리보기 ───────────────────────────────

function PreviewCard({ preview, onExecute }: { preview: TransferPreview; onExecute: () => void }) {
  const empty = preview.items.length === 0
  return (
    <Card
      className="surface-card"
      title={`${formatMonth(preview.billingMonth)} 청구분 이체 예정`}
      extra={
        <Button type="primary" size="large" icon={<SendOutlined />} onClick={onExecute} disabled={empty}>
          이체 등록
        </Button>
      }
    >
      <Alert
        type="info"
        showIcon
        style={{ marginBottom: 16 }}
        title={empty ? '마감은 확정됐지만 이 달에 카드사가 보낸 청구가 없어서 이체할 대금이 없어요.' : '마감이 확정됐어요. 카드사가 보낸 청구 총액만큼 이체를 등록해요.'}
        description={
          empty
            ? undefined
            : '등록하면 승인 대기가 되고, 등록한 사람이 아닌 다른 재무 담당자가 승인해야 은행으로 나가요. 금액은 서버가 확정 때 받은 청구 내역으로 다시 계산해요.'
        }
      />
      <PreviewTable preview={preview} />
    </Card>
  )
}

function PreviewTable({ preview }: { preview: TransferPreview }) {
  return (
    <Table
      size="middle"
      rowKey="cardCompanyCode"
      pagination={false}
      dataSource={preview.items}
      columns={[
        { title: '카드사', dataIndex: 'cardCompanyName' },
        {
          title: '입금 계좌',
          key: 'account',
          render: (_, r) => (
            <span className="num">
              모의은행({r.depositBankCode}) {r.depositAccountNo} · {r.depositHolderName}
            </span>
          ),
        },
        { title: '금액', dataIndex: 'amount', align: 'right', render: (v: number) => <Money value={v} strong /> },
      ]}
      summary={() => (
        <Table.Summary.Row>
          <Table.Summary.Cell index={0} colSpan={2}>
            <b>합계</b>
          </Table.Summary.Cell>
          <Table.Summary.Cell index={1} align="right">
            <Money value={preview.totalAmount} strong style={{ fontSize: 16 }} />
          </Table.Summary.Cell>
        </Table.Summary.Row>
      )}
    />
  )
}

// ── 이체 등록 창(열릴 때 멱등키 생성) ───────────────

function RegisterModal({
  preview,
  onClose,
  onFinished,
}: {
  preview: TransferPreview
  onClose: () => void
  onFinished: () => void
}) {
  const { message } = App.useApp()
  const idem = useIdempotencyKey()
  const execute = useMutation({
    mutationFn: () => registerTransfer(preview.billingMonth, idem.key),
    onSuccess: (res) => {
      idem.settle()
      // V9 서버는 승인 대기(PENDING)로 등록만 한다. V9 전 서버는 바로 은행에 요청한다.
      if (res.transfers.some((t) => t.status === 'PENDING')) {
        message.success(`${res.transfers.length}건을 등록했어요. 다른 재무 담당자가 승인하면 은행으로 나가요.`)
      } else {
        message.success(`${res.transfers.length}건의 이체를 은행에 요청했어요.`)
      }
      onFinished()
    },
    onError: (err) => {
      idem.settle(err)
      if (err instanceof ApiError && (err.isNoResponse || err.status >= 500)) {
        // 서버에는 요청이 들어갔을 수 있으므로 실패로 보지 않고 목록으로 다시 확인한다(팀 합의 11/27)
        message.warning('응답이 늦어지고 있어요. 이체 목록에서 결과를 확인할게요.')
        onFinished()
        return
      }
      message.error(errorMessage(err))
      if (err instanceof ApiError && (err.code === 'TRANSFER_ALREADY_EXISTS' || err.code === 'CLOSING_NOT_CONFIRMED')) {
        onFinished()
      }
    },
  })

  return (
    <Modal
      open
      width={640}
      title={`${formatMonth(preview.billingMonth)} 카드 대금 이체 등록`}
      okText={`${preview.totalAmount.toLocaleString('ko-KR')}원 이체 등록`}
      okButtonProps={{ icon: <SendOutlined />, loading: execute.isPending }}
      cancelText="취소"
      cancelButtonProps={{ disabled: execute.isPending }}
      onOk={() => execute.mutate()}
      onCancel={onClose}
      mask={{ closable: !execute.isPending }}
      closable={!execute.isPending}
    >
      <Typography.Paragraph>
        아래 계좌로 보낼 이체를 등록해요. 등록하면 <b>승인 대기</b>가 되고, 등록한 사람이 아닌 다른 재무 담당자가 승인해야
        은행으로 나가요.
      </Typography.Paragraph>
      <PreviewTable preview={preview} />
      <Typography.Paragraph type="secondary" style={{ fontSize: 12, marginTop: 12, marginBottom: 0 }}>
        이체번호는 서버가 만들어 은행에 보내요. 같은 요청이 두 번 가도 은행은 한 번만 처리해요.
      </Typography.Paragraph>
    </Modal>
  )
}

// ── 승인 대기 안내 ─────────────────────────────────

function PendingNotice({ pending }: { pending: Transfer[] }) {
  const session = useSession()
  const approvable = pending.filter((t) => t.approvable)
  const mine = session?.loginId ? pending.filter((t) => t.createdBy === session.loginId) : []
  return (
    <Alert
      style={{ marginTop: 16 }}
      type={approvable.length ? 'warning' : 'info'}
      showIcon
      icon={<SafetyCertificateOutlined />}
      title={
        approvable.length
          ? `승인을 기다리는 이체가 ${approvable.length}건 있어요. 금액과 계좌를 확인하고 승인해 주세요.`
          : `승인 대기 ${pending.length}건. 다른 재무 담당자가 승인하면 은행으로 나가요.`
      }
      description={
        mine.length === pending.length
          ? '본인이 등록한 이체는 직접 승인할 수 없어요(입력자와 승인자 분리). 다른 재무 담당자에게 승인을 요청해 주세요.'
          : '승인하지 않은 이체는 은행에 가지 않아요.'
      }
    />
  )
}

/** 등록자·승인자 한 줄. V9 전 서버는 createdBy를 보내지 않아 아무것도 그리지 않는다 */
function MakerChecker({ t }: { t: Transfer }) {
  if (!t.createdBy) return null
  return (
    <Typography.Text type="secondary" style={{ display: 'block', marginTop: 10, fontSize: 13 }}>
      <UserOutlined /> 등록 <span className="num">{t.createdBy}</span>
      {t.approvedBy ? (
        <>
          {' '}
          · 승인 <span className="num">{t.approvedBy}</span>
          {t.approvedAt ? <span className="num"> ({formatDateTime(t.approvedAt)})</span> : null}
        </>
      ) : (
        ' · 승인 전'
      )}
    </Typography.Text>
  )
}

// ── 이체 한 건 ─────────────────────────────────────

function TransferCard({
  transfer: t,
  now,
  onOpen,
  onChanged,
}: {
  transfer: Transfer
  now: number
  onOpen: () => void
  onChanged: () => void
}) {
  const { message } = App.useApp()
  const session = useSession()
  const [approveOpen, setApproveOpen] = useState(false)
  const inquiry = useMutation({
    mutationFn: () => inquireTransfer(t.transferNo),
    onSuccess: (res) => {
      message.success(
        res.status === 'DONE' ? `${t.cardCompanyName} 이체가 은행에서 완료된 것을 확인했어요.` : '은행에 다시 물어봤어요.',
      )
      onChanged()
    },
    onError: (err) => {
      message.error(errorMessage(err))
      onChanged()
    },
  })

  const borderColor =
    t.status === 'MANUAL_CHECK'
      ? colors.danger
      : t.status === 'PROCESSING' || (t.status === 'PENDING' && t.approvable)
        ? colors.warning
        : colors.border
  const isMine = !!session?.loginId && t.createdBy === session.loginId
  const secondsLeft = t.nextInquiryAt ? Math.max(0, Math.ceil((dayjs(t.nextInquiryAt).valueOf() - now) / 1000)) : null
  const canInquire = t.status === 'PROCESSING' || t.status === 'MANUAL_CHECK'

  return (
    <Card className="surface-card" style={{ borderColor, borderWidth: t.status === 'MANUAL_CHECK' ? 2 : 1 }} styles={{ body: { padding: 20 } }}>
      <Flex justify="space-between" align="center" gap={16} wrap>
        <Flex align="center" gap={14} style={{ minWidth: 260 }}>
          <div
            style={{
              width: 44,
              height: 44,
              borderRadius: 12,
              display: 'grid',
              placeItems: 'center',
              background: colors.primarySoft,
              color: colors.primary,
              fontSize: 20,
            }}
          >
            <BankOutlined />
          </div>
          <div>
            <Flex align="center" gap={8}>
              <Typography.Text strong style={{ fontSize: 16 }}>
                {t.cardCompanyName}
              </Typography.Text>
              <StatusTag codes={TRANSFER_STATUS} value={t.status} />
            </Flex>
            <div className="num" style={{ fontSize: 12, color: colors.muted }}>
              {t.transferNo} · {t.depositAccountNo}
            </div>
          </div>
        </Flex>
        <Money value={t.amount} strong style={{ fontSize: 20 }} />
        <Flex gap={8}>
          <Button icon={<HistoryOutlined />} onClick={onOpen}>
            이력
          </Button>
          {t.approvable === true && (
            <Button type="primary" icon={<SafetyCertificateOutlined />} onClick={() => setApproveOpen(true)}>
              승인
            </Button>
          )}
          {canInquire && (
            <Tooltip title="이 이체번호로 은행에 처리 결과를 바로 다시 물어봐요">
              <Button
                type={t.status === 'MANUAL_CHECK' ? 'primary' : 'default'}
                icon={<ReloadOutlined />}
                loading={inquiry.isPending}
                onClick={() => inquiry.mutate()}
              >
                다시 조회
              </Button>
            </Tooltip>
          )}
        </Flex>
      </Flex>

      <MakerChecker t={t} />

      {t.status === 'PENDING' && (
        <Typography.Text type="secondary" style={{ display: 'block', marginTop: 6, fontSize: 13 }}>
          {t.approvable
            ? '승인하면 바로 은행에 이체를 요청해요.'
            : isMine
              ? '본인이 등록한 이체라 다른 재무 담당자가 승인해야 해요.'
              : '승인 전이라 은행에는 아직 보내지 않았어요.'}
        </Typography.Text>
      )}

      {t.status === 'REQUESTED' && (
        <Typography.Text type="secondary" style={{ display: 'block', marginTop: 12 }}>
          <SyncOutlined spin /> 은행에 요청했어요. 응답을 기다리는 중이에요.
        </Typography.Text>
      )}

      {t.status === 'PROCESSING' && (
        <Alert
          style={{ marginTop: 14 }}
          type="warning"
          showIcon
          icon={<SyncOutlined spin />}
          title="은행 응답이 늦어 처리 중이에요. 실패가 아니에요."
          description={
            <div>
              은행이 이미 이체했을 수 있어서 같은 이체번호로 결과를 다시 물어보고 있어요.
              <Flex align="center" gap={12} style={{ marginTop: 8 }}>
                <Progress
                  percent={(t.inquiryCount / MAX_INQUIRY) * 100}
                  steps={MAX_INQUIRY}
                  showInfo={false}
                  strokeColor={colors.warning}
                />
                <span className="num">
                  재조회 {t.inquiryCount} / {MAX_INQUIRY}회
                  {secondsLeft !== null ? ` · 다음 조회까지 ${secondsLeft}초` : ''}
                </span>
              </Flex>
            </div>
          }
        />
      )}

      {t.status === 'MANUAL_CHECK' && (
        <Alert
          style={{ marginTop: 14 }}
          type="error"
          showIcon
          title={`재조회 ${MAX_INQUIRY}회 동안 은행 결과를 확인하지 못했어요.`}
          description="은행에서 이미 돈이 나갔을 수 있어서 다시 이체하지 않아요. [다시 조회]로 결과를 확인하거나, 다음 날 이체 대사로 확정해 주세요."
        />
      )}

      {t.status === 'DONE' && (
        <Typography.Text type="secondary" style={{ display: 'block', marginTop: 12, fontSize: 13 }}>
          <CheckCircleFilled style={{ color: colors.success }} /> {formatDateTime(t.completedAt)} 완료 · 은행 결과 {t.bankResultCode}{' '}
          {t.bankResultMessage}
          {t.inquiryCount > 0 ? ` · 자동 재조회 ${t.inquiryCount}회` : ''}
        </Typography.Text>
      )}

      {t.status === 'FAILED' && (
        <Alert
          style={{ marginTop: 14 }}
          type="error"
          showIcon
          title={`은행이 이체를 거절했어요. ${t.bankResultMessage ?? ''}`}
          description="실패한 이체를 다시 보내는 기능은 이번 범위에 없어요."
        />
      )}

      {approveOpen && (
        <ApproveModal
          transfer={t}
          onClose={() => setApproveOpen(false)}
          onFinished={() => {
            setApproveOpen(false)
            onChanged()
          }}
        />
      )}
    </Card>
  )
}

// ── 이체 승인 창(열릴 때 멱등키 생성, API-PAY-006) ──

function ApproveModal({ transfer: t, onClose, onFinished }: { transfer: Transfer; onClose: () => void; onFinished: () => void }) {
  const { message } = App.useApp()
  const idem = useIdempotencyKey()
  const approve = useMutation({
    mutationFn: () => approveTransfer(t.transferNo, idem.key),
    onSuccess: () => {
      idem.settle()
      message.success(`${t.cardCompanyName} 이체를 승인했어요. 은행에 요청해요.`)
      onFinished()
    },
    onError: (err) => {
      idem.settle(err)
      if (err instanceof ApiError && (err.isNoResponse || err.status >= 500)) {
        // 승인이 커밋됐을 수 있으니 실패로 보지 않고 목록으로 다시 확인한다(팀 합의 11/27)
        message.warning('응답이 늦어지고 있어요. 이체 목록에서 결과를 확인할게요.')
        onFinished()
        return
      }
      message.error(errorMessage(err))
      // 403 본인 등록, 409 이미 승인됨: 목록을 새로 받아 버튼 상태를 맞춘다
      if (err instanceof ApiError && (err.status === 403 || err.status === 409 || err.status === 404)) onFinished()
    },
  })

  return (
    <Modal
      open
      width={520}
      title={`${t.cardCompanyName} 이체 승인`}
      okText={`${t.amount.toLocaleString('ko-KR')}원 승인하고 보내기`}
      okButtonProps={{ icon: <SafetyCertificateOutlined />, loading: approve.isPending }}
      cancelText="취소"
      cancelButtonProps={{ disabled: approve.isPending }}
      onOk={() => approve.mutate()}
      onCancel={onClose}
      mask={{ closable: !approve.isPending }}
      closable={!approve.isPending}
    >
      <Descriptions
        size="small"
        column={1}
        bordered
        items={[
          { key: 'amount', label: '금액', children: <Money value={t.amount} strong /> },
          { key: 'account', label: '입금 계좌', children: <span className="num">{t.depositBankCode} {t.depositAccountNo}</span> },
          { key: 'month', label: '청구월', children: formatMonth(t.billingMonth) },
          { key: 'no', label: '이체번호', children: <span className="num">{t.transferNo}</span> },
          { key: 'maker', label: '등록자', children: <span className="num">{t.createdBy}</span> },
        ]}
      />
      <Typography.Paragraph type="secondary" style={{ fontSize: 12, marginTop: 12, marginBottom: 0 }}>
        승인하면 바로 은행에 이체를 요청하고, 보낸 뒤에는 되돌릴 수 없어요. 두 사람이 동시에 승인해도 은행 요청은 한 번만 나가요.
      </Typography.Paragraph>
    </Modal>
  )
}

// ── 이체 이력 서랍 ─────────────────────────────────

function TransferDrawer({ transferNo, onClose }: { transferNo: string | null; onClose: () => void }) {
  const detail = useQuery({
    queryKey: transferKeys.detail(transferNo ?? ''),
    queryFn: () => getTransfer(transferNo!),
    enabled: transferNo !== null,
    refetchInterval: (q) => {
      const s = q.state.data?.status
      return s === 'REQUESTED' || s === 'PROCESSING' ? 3_000 : false
    },
  })
  const t = detail.data

  return (
    <Drawer open={transferNo !== null} onClose={onClose} size={560} title={`이체 ${transferNo ?? ''}`}>
      {detail.isPending ? (
        <Skeleton active />
      ) : detail.isError ? (
        <ErrorAlert error={detail.error} />
      ) : t ? (
        <>
          <Descriptions
            size="small"
            column={2}
            items={[
              { key: 'company', label: '카드사', children: t.cardCompanyName },
              { key: 'status', label: '상태', children: <StatusTag codes={TRANSFER_STATUS} value={t.status} /> },
              { key: 'amount', label: '금액', children: <Money value={t.amount} strong /> },
              { key: 'month', label: '청구월', children: formatMonth(t.billingMonth) },
              { key: 'account', label: '입금 계좌', children: `${t.depositBankCode} ${t.depositAccountNo}`, span: 2 },
              ...(t.createdBy
                ? [
                    { key: 'maker', label: '등록자', children: t.createdBy },
                    { key: 'checker', label: '승인자', children: t.approvedBy ?? '승인 전' },
                  ]
                : []),
              { key: 'requested', label: '요청', children: formatDateTimeSec(t.requestedAt) },
              { key: 'completed', label: '완료', children: formatDateTimeSec(t.completedAt) },
            ]}
          />
          <Typography.Title level={5} style={{ marginTop: 24 }}>
            요청·응답·재조회 이력
          </Typography.Title>
          <Timeline
            items={t.history.map((h) => ({
              color:
                h.toStatus === 'DONE'
                  ? 'green'
                  : h.toStatus === 'MANUAL_CHECK' || h.toStatus === 'FAILED'
                    ? 'red'
                    : h.eventType === 'TIMEOUT' || h.detailMessage?.includes('timed out')
                      ? 'orange'
                      : 'blue',
              content: (
                <div>
                  <Flex gap={8} align="baseline" wrap>
                    <Typography.Text strong>
                      {TRANSFER_EVENT[h.eventType]}
                      {h.inquirySeq ? ` ${h.inquirySeq}차` : ''}
                    </Typography.Text>
                    <Typography.Text type="secondary" className="num" style={{ fontSize: 12 }}>
                      {formatDateTimeSec(h.occurredAt)}
                    </Typography.Text>
                  </Flex>
                  <div style={{ fontSize: 13 }}>
                    {h.fromStatus ? `${TRANSFER_STATUS[h.fromStatus].label} → ` : ''}
                    {TRANSFER_STATUS[h.toStatus].label}
                    {h.httpStatus ? ` · HTTP ${h.httpStatus}` : ''}
                    {h.bankResultCode ? ` · 은행 결과 ${h.bankResultCode}` : ''}
                  </div>
                  {h.detailMessage && <div style={{ fontSize: 12, color: colors.muted }}>{h.detailMessage}</div>}
                </div>
              ),
            }))}
          />
        </>
      ) : null}
    </Drawer>
  )
}
