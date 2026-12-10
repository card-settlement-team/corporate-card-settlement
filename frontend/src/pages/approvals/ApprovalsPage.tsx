import { CheckCircleFilled, CheckOutlined, CloseOutlined } from '@ant-design/icons'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  App,
  Badge,
  Button,
  Card,
  Descriptions,
  Drawer,
  Empty,
  Flex,
  Form,
  Input,
  Modal,
  Segmented,
  Skeleton,
  Table,
  Tag,
  Tooltip,
  Typography,
} from 'antd'
import type { TableProps } from 'antd'
import dayjs from 'dayjs'
import { useState } from 'react'
import { approvalKeys, approveClaim, getApprovals, rejectClaim } from '../../api/approvals'
import { claimKeys, getClaim } from '../../api/claims'
import { ApiError } from '../../api/client'
import { homeKeys } from '../../api/home'
import type { ApprovalBox, ApprovalItem } from '../../api/types'
import { colors } from '../../app/theme'
import { ClaimDetailView } from '../../components/claims/ClaimDetailView'
import { ErrorAlert } from '../../components/ErrorAlert'
import { Money } from '../../components/Money'
import { PageHeader } from '../../components/PageHeader'
import { StatusTag } from '../../components/StatusTag'
import { CLAIM_STATUS } from '../../lib/codes'
import { errorMessage, toFormFields } from '../../lib/errors'
import { formatDateTime } from '../../lib/format'

// 결재함(기획서 6장, API-APV-001·002·003, CLM-006)
// 실제 서비스에서 가져온 것
// - 결재 대기 / 처리 완료 두 목록(SAP Concur 'Approvals' 보기 전환)
// - 목록에서 바로 승인·반려, 내용을 열어 보고 승인(Concur는 열어 보고 승인을 권장)
// - 여러 건 선택 시 아래에 건수·합계 바와 일괄 승인(고위드)
// - 주말·심야·고액 사용은 '한 번 더 확인' 표시(고위드·Ramp의 정책 확인 표시)
// - 결재선·결재 이력(Concur Approval Flow·Audit Trail)
// approvable·확인 표시는 화면 안내용이고, 실제 판단은 서버가 승인 때 다시 한다.

const QUICK_REASONS = [
  '용도를 구체적으로 적어 주세요.',
  '계정과목이 맞지 않아요. 다시 확인해 주세요.',
  '부서 배부 비율을 다시 확인해 주세요.',
  '업무와 관련 없는 사용으로 보여요.',
]

function waitingText(submittedAt: string) {
  const days = dayjs().startOf('day').diff(dayjs(submittedAt).startOf('day'), 'day')
  if (days <= 0) return '오늘'
  return `${days}일째`
}

/** 승인 때 예산 차감에서 나는 오류(API-APV-002, DEC-46) */
const BUDGET_ERRORS = ['BUDGET_INSUFFICIENT', 'BUDGET_NOT_ALLOCATED', 'LOCK_TIMEOUT']

export function ApprovalsPage() {
  const { message, modal } = App.useApp()
  const queryClient = useQueryClient()
  const [box, setBox] = useState<ApprovalBox>('PENDING')
  const [selectedIds, setSelectedIds] = useState<number[]>([])
  const [openId, setOpenId] = useState<number | null>(null)
  const [rejectTarget, setRejectTarget] = useState<ApprovalItem | null>(null)
  const [bulkRunning, setBulkRunning] = useState(false)

  const pending = useQuery({ queryKey: approvalKeys.box('PENDING'), queryFn: () => getApprovals('PENDING') })
  const done = useQuery({ queryKey: approvalKeys.box('DONE'), queryFn: () => getApprovals('DONE'), enabled: box === 'DONE' })
  const list = box === 'PENDING' ? pending : done
  const rows = list.data?.items ?? []

  const refreshAll = () => {
    queryClient.invalidateQueries({ queryKey: approvalKeys.all })
    queryClient.invalidateQueries({ queryKey: homeKeys.summary })
    queryClient.invalidateQueries({ queryKey: claimKeys.all })
  }

  /** 이미 처리된 결의(다른 창·동시 승인)면 목록을 새로 고친다 */
  const handleDecisionError = (err: unknown) => {
    if (err instanceof ApiError && (err.code === 'CLAIM_NOT_SUBMITTED' || err.code === 'CLAIM_NOT_FOUND')) {
      refreshAll()
    }
  }

  const approve = useMutation({
    mutationFn: (claimId: number) => approveClaim(claimId),
    onSuccess: (res) => {
      message.success(`결의 ${res.claimId}번을 승인했어요. 전표 ${res.entryNo ?? ''}가 만들어졌어요.`)
      setSelectedIds((ids) => ids.filter((id) => id !== res.claimId))
      if (openId === res.claimId) setOpenId(null)
      refreshAll()
    },
    onError: (err) => {
      if (err instanceof ApiError && BUDGET_ERRORS.includes(err.code)) {
        // 예산 통제(DEC-46): 승인이 통째로 취소되고 결의는 결재 대기로 남는다. 토스트보다 오래 보이게 창으로 안내
        modal.warning({
          title: err.code === 'LOCK_TIMEOUT' ? '다른 처리와 겹쳐 승인하지 못했어요' : '부서 예산 때문에 승인하지 못했어요',
          content: (
            <div>
              <p style={{ margin: '8px 0' }}>{err.message}</p>
              <Typography.Text type="secondary" style={{ fontSize: 13 }}>
                {err.code === 'LOCK_TIMEOUT'
                  ? '결의는 결재 대기로 그대로 있어요. 잠시 후 다시 승인해 주세요.'
                  : err.code === 'BUDGET_NOT_ALLOCATED'
                    ? '결의는 결재 대기로 그대로 있어요. 이 결의가 들어갈 달의 부서 예산이 아직 없어요. 재무팀이 그 달 예산을 배정하면 다시 승인할 수 있어요.'
                    : '결의는 결재 대기로 그대로 있어요. 재무팀이 부서 예산 화면에서 다른 부서 잔액을 옮겨 오면 다시 승인할 수 있어요.'}
              </Typography.Text>
            </div>
          ),
        })
        return
      }
      message.error(errorMessage(err))
      handleDecisionError(err)
    },
  })

  const approveSelected = async () => {
    const targets = (pending.data?.items ?? []).filter((r) => selectedIds.includes(r.claimId))
    if (targets.length === 0) return
    setBulkRunning(true)
    const failures: { item: ApprovalItem; message: string }[] = []
    // 일괄 승인 API가 없으므로 한 건씩 차례로 보낸다(각각 서버가 잠금·상태를 다시 확인).
    for (const item of targets) {
      try {
        await approveClaim(item.claimId)
      } catch (err) {
        failures.push({ item, message: errorMessage(err) })
      }
    }
    setBulkRunning(false)
    setSelectedIds([])
    refreshAll()
    const okCount = targets.length - failures.length
    if (failures.length === 0) {
      message.success(`${okCount}건을 승인했어요.`)
    } else {
      modal.warning({
        title: `${okCount}건 승인, ${failures.length}건은 승인하지 못했어요`,
        content: (
          <ul style={{ paddingInlineStart: 18, margin: '8px 0 0' }}>
            {failures.map((f) => (
              <li key={f.item.claimId}>
                결의 {f.item.claimId} ({f.item.writerName}): {f.message}
              </li>
            ))}
          </ul>
        ),
      })
    }
  }

  const selectedRows = (pending.data?.items ?? []).filter((r) => selectedIds.includes(r.claimId))
  const selectedSum = selectedRows.reduce((s, r) => s + r.totalAmount, 0)

  const baseColumns: TableProps<ApprovalItem>['columns'] = [
    {
      title: '작성자',
      key: 'writer',
      width: 150,
      render: (_, r) => (
        <div>
          <div style={{ fontWeight: 600 }}>{r.writerName}</div>
          <div style={{ fontSize: 12, color: colors.muted }}>{r.writerDepartmentName}</div>
        </div>
      ),
    },
    {
      title: '내용',
      key: 'summary',
      render: (_, r) => (
        <div>
          <Typography.Text>{r.summary}</Typography.Text>
          <div style={{ fontSize: 12, color: colors.muted }}>
            결의 {r.claimId} · 카드 내역 {r.itemCount}건
          </div>
        </div>
      ),
    },
    {
      title: '금액',
      dataIndex: 'totalAmount',
      align: 'right',
      width: 130,
      render: (v: number) => <Money value={v} strong />,
    },
  ]

  const pendingColumns: TableProps<ApprovalItem>['columns'] = [
    {
      title: '상신',
      dataIndex: 'submittedAt',
      width: 150,
      render: (v: string) => (
        <div>
          <div className="num">{formatDateTime(v)}</div>
          <Tag color={waitingText(v) === '오늘' ? 'blue' : 'orange'} style={{ marginTop: 2 }}>
            {waitingText(v)} 대기
          </Tag>
        </div>
      ),
    },
    ...baseColumns,
    {
      title: '',
      key: 'actions',
      width: 170,
      align: 'right',
      render: (_, r) => (
        <Flex gap={6} justify="flex-end" onClick={(e) => e.stopPropagation()}>
          <Button
            size="small"
            danger
            icon={<CloseOutlined />}
            disabled={!r.approvable || bulkRunning}
            onClick={() => setRejectTarget(r)}
          >
            반려
          </Button>
          <Tooltip title={r.approvable ? undefined : '본인이 작성한 결의는 승인할 수 없어요'}>
            <Button
              size="small"
              type="primary"
              icon={<CheckOutlined />}
              disabled={!r.approvable || bulkRunning}
              loading={approve.isPending && approve.variables === r.claimId}
              onClick={() => approve.mutate(r.claimId)}
            >
              승인
            </Button>
          </Tooltip>
        </Flex>
      ),
    },
  ]

  const doneColumns: TableProps<ApprovalItem>['columns'] = [
    {
      title: '처리',
      dataIndex: 'decidedAt',
      width: 150,
      render: (v: string | null) => <span className="num">{formatDateTime(v)}</span>,
    },
    ...baseColumns,
    {
      title: '결과',
      dataIndex: 'claimStatus',
      width: 90,
      align: 'center',
      render: (v: ApprovalItem['claimStatus']) => <StatusTag codes={CLAIM_STATUS} value={v} />,
    },
  ]

  const pendingCount = pending.data?.totalCount ?? 0

  return (
    <>
      <PageHeader title="결재함" description="부서원이 올린 지출결의를 확인하고 승인하거나 반려해요." />

      <Card className="surface-card" styles={{ body: { padding: 0 } }}>
        <Flex justify="space-between" align="center" style={{ padding: '14px 20px' }} wrap gap={8}>
          <Segmented<ApprovalBox>
            value={box}
            onChange={(v) => {
              setBox(v)
              setSelectedIds([])
            }}
            options={[
              {
                value: 'PENDING',
                label: (
                  <Flex align="center" gap={6} style={{ padding: '0 4px' }}>
                    결재 대기
                    <Badge count={pendingCount} size="small" showZero color={pendingCount ? colors.danger : '#d1d5db'} />
                  </Flex>
                ),
              },
              { value: 'DONE', label: <span style={{ padding: '0 4px' }}>처리 완료</span> },
            ]}
          />
          <Typography.Text type="secondary" style={{ fontSize: 13 }}>
            {box === 'PENDING' ? '최근에 올라온 결의부터 보여요. 줄을 누르면 내용을 자세히 볼 수 있어요.' : '내가 승인·반려한 결의예요.'}
          </Typography.Text>
        </Flex>

        {list.isError ? (
          <div style={{ padding: 20 }}>
            <ErrorAlert error={list.error} />
          </div>
        ) : (
          <Table<ApprovalItem>
            rowKey="claimId"
            loading={list.isPending}
            dataSource={rows}
            columns={box === 'PENDING' ? pendingColumns : doneColumns}
            pagination={false}
            onRow={(r) => ({ onClick: () => setOpenId(r.claimId), style: { cursor: 'pointer' } })}
            rowSelection={
              box === 'PENDING'
                ? {
                    selectedRowKeys: selectedIds,
                    onChange: (keys) => setSelectedIds(keys as number[]),
                    getCheckboxProps: (r) => ({ disabled: !r.approvable }),
                  }
                : undefined
            }
            locale={{
              emptyText:
                box === 'PENDING' ? (
                  <Flex vertical align="center" gap={8} style={{ padding: '32px 0' }}>
                    <CheckCircleFilled style={{ fontSize: 32, color: colors.success }} />
                    <Typography.Text strong>결재할 결의가 없어요</Typography.Text>
                    <Typography.Text type="secondary">새 결의가 올라오면 상단 알림에 숫자로 보여 드려요.</Typography.Text>
                  </Flex>
                ) : (
                  <Empty description="아직 처리한 결의가 없어요" />
                ),
            }}
          />
        )}
      </Card>

      {/* 여러 건 선택 시 아래 바 */}
      {box === 'PENDING' && selectedIds.length > 0 && (
        <div
          style={{
            position: 'sticky',
            bottom: 16,
            marginTop: 16,
            background: colors.navy,
            color: '#fff',
            borderRadius: 12,
            padding: '12px 20px',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            boxShadow: '0 8px 24px rgba(15,27,61,0.25)',
          }}
        >
          <span>
            <b className="num">{selectedIds.length}건</b> 선택 · 합계{' '}
            <Money value={selectedSum} strong style={{ color: '#fff' }} />
          </span>
          <Flex gap={8}>
            <Button ghost onClick={() => setSelectedIds([])} disabled={bulkRunning}>
              선택 해제
            </Button>
            <Button type="primary" icon={<CheckOutlined />} loading={bulkRunning} onClick={approveSelected}>
              선택한 {selectedIds.length}건 승인
            </Button>
          </Flex>
        </div>
      )}

      <ClaimDrawer
        claimId={openId}
        onClose={() => setOpenId(null)}
        approving={approve.isPending && approve.variables === openId}
        onApprove={(id) => approve.mutate(id)}
        onReject={(item) => setRejectTarget(item)}
        pendingItem={(pending.data?.items ?? []).find((r) => r.claimId === openId) ?? null}
      />

      <RejectModal
        target={rejectTarget}
        onClose={() => setRejectTarget(null)}
        onDone={(claimId) => {
          setRejectTarget(null)
          setSelectedIds((ids) => ids.filter((id) => id !== claimId))
          if (openId === claimId) setOpenId(null)
          refreshAll()
        }}
        onConflict={handleDecisionError}
      />
    </>
  )
}

// ── 상세 서랍 ───────────────────────────────────────

function ClaimDrawer({
  claimId,
  pendingItem,
  approving,
  onClose,
  onApprove,
  onReject,
}: {
  claimId: number | null
  pendingItem: ApprovalItem | null
  approving: boolean
  onClose: () => void
  onApprove: (claimId: number) => void
  onReject: (item: ApprovalItem) => void
}) {
  const detail = useQuery({
    queryKey: claimKeys.detail(claimId ?? 0),
    queryFn: () => getClaim(claimId!),
    enabled: claimId !== null,
  })
  const claim = detail.data
  const canDecide = !!pendingItem && pendingItem.approvable && claim?.claimStatus === 'SUBMITTED'

  return (
    <Drawer
      open={claimId !== null}
      onClose={onClose}
      size={620}
      title={
        <Flex align="center" gap={10}>
          결의 {claimId}
          {claim && <StatusTag codes={CLAIM_STATUS} value={claim.claimStatus} />}
        </Flex>
      }
      footer={
        canDecide ? (
          <Flex justify="flex-end" gap={8}>
            <Button danger icon={<CloseOutlined />} onClick={() => onReject(pendingItem!)}>
              반려
            </Button>
            <Button type="primary" icon={<CheckOutlined />} loading={approving} onClick={() => onApprove(claimId!)}>
              승인
            </Button>
          </Flex>
        ) : undefined
      }
    >
      {detail.isPending ? (
        <Skeleton active paragraph={{ rows: 8 }} />
      ) : detail.isError ? (
        <ErrorAlert error={detail.error} />
      ) : claim ? (
        <>
          <Descriptions
            size="small"
            column={2}
            style={{ marginBottom: 16 }}
            items={[
              { key: 'writer', label: '작성자', children: `${claim.writer.name}${pendingItem ? ` · ${pendingItem.writerDepartmentName}` : ''}` },
              { key: 'amount', label: '합계', children: <Money value={claim.totalAmount} strong /> },
              {
                key: 'submitted',
                label: '상신',
                children: formatDateTime(claim.history.filter((h) => h.actionType === 'SUBMIT').at(-1)?.actedAt),
              },
              { key: 'entry', label: '전표', children: claim.entryNo ?? '승인하면 만들어져요' },
            ]}
          />
          <ClaimDetailView claim={claim} showHints={claim.claimStatus === 'SUBMITTED'} />
        </>
      ) : null}
    </Drawer>
  )
}

// ── 반려 사유 ───────────────────────────────────────

function RejectModal({
  target,
  onClose,
  onDone,
  onConflict,
}: {
  target: ApprovalItem | null
  onClose: () => void
  onDone: (claimId: number) => void
  onConflict: (err: unknown) => void
}) {
  const { message } = App.useApp()
  const [form] = Form.useForm<{ reason: string }>()
  const reject = useMutation({
    mutationFn: ({ claimId, reason }: { claimId: number; reason: string }) => rejectClaim(claimId, reason),
    onSuccess: (res) => {
      message.success(`결의 ${res.claimId}번을 반려했어요. 작성자가 고쳐서 다시 올릴 수 있어요.`)
      form.resetFields()
      onDone(res.claimId)
    },
    onError: (err) => {
      const fields = toFormFields(err)
      if (fields.length > 0) form.setFields(fields as Parameters<typeof form.setFields>[0])
      onConflict(err)
    },
  })

  return (
    <Modal
      open={target !== null}
      title={target ? `결의 ${target.claimId} 반려` : '반려'}
      okText="반려"
      okButtonProps={{ danger: true, loading: reject.isPending }}
      cancelText="취소"
      onCancel={() => {
        reject.reset()
        form.resetFields()
        onClose()
      }}
      onOk={() =>
        form
          .validateFields()
          .then((v) => target && reject.mutate({ claimId: target.claimId, reason: v.reason.trim() }))
          // 입력 검사 실패는 칸 아래에 이미 보이므로 따로 처리하지 않는다
          .catch(() => undefined)
      }
      destroyOnHidden
    >
      {target && (
        <Typography.Paragraph type="secondary">
          {target.writerName} · {target.summary} · <Money value={target.totalAmount} />
        </Typography.Paragraph>
      )}
      {reject.error && !(reject.error instanceof ApiError && reject.error.fieldErrors.length > 0) && (
        <ErrorAlert error={reject.error} style={{ marginBottom: 12 }} />
      )}
      <Form form={form} layout="vertical" requiredMark={false}>
        <Form.Item
          name="reason"
          label="반려 사유"
          rules={[
            { required: true, whitespace: true, message: '반려 사유를 적어 주세요.' },
            { max: 500, message: '500자 이내로 적어 주세요.' },
          ]}
          extra="작성자에게 그대로 보여요. 무엇을 고치면 되는지 적어 주세요."
        >
          <Input.TextArea rows={4} maxLength={500} showCount placeholder="예: 용도를 구체적으로 적어 주세요." />
        </Form.Item>
      </Form>
      <Flex gap={6} wrap>
        {QUICK_REASONS.map((r) => (
          <Tag
            key={r}
            style={{ cursor: 'pointer', marginInlineEnd: 0 }}
            onClick={() => form.setFields([{ name: 'reason', value: r, errors: [] }])}
          >
            {r}
          </Tag>
        ))}
      </Flex>
    </Modal>
  )
}
