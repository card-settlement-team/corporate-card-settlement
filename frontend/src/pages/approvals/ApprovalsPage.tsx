import { CheckCircleFilled, CheckOutlined, CloseOutlined, RightOutlined } from '@ant-design/icons'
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
  '계정과목을 다시 확인해 주세요.',
  '부서 배부 비율을 다시 확인해 주세요.',
  '업무 관련성을 확인할 수 없습니다.',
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
  const [openId, setOpenId] = useState<number | null>(null)
  const [rejectTarget, setRejectTarget] = useState<ApprovalItem | null>(null)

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
      message.success(`결의 ${res.claimId}번이 승인되었습니다. 전표 ${res.entryNo ?? ''}`)
      if (openId === res.claimId) setOpenId(null)
      refreshAll()
    },
    onError: (err) => {
      if (err instanceof ApiError && BUDGET_ERRORS.includes(err.code)) {
        // 예산 통제(DEC-46): 승인이 통째로 취소되고 결의는 결재 대기로 남는다. 토스트보다 오래 보이게 창으로 안내
        modal.warning({
          title: err.code === 'LOCK_TIMEOUT' ? '다른 처리와 겹쳐 승인되지 않았습니다' : '부서 예산 부족으로 승인되지 않았습니다',
          content: (
            <div>
              <p style={{ margin: '8px 0' }}>{err.message}</p>
              <Typography.Text type="secondary" style={{ fontSize: 13 }}>
                {err.code === 'LOCK_TIMEOUT'
                  ? '결재 대기 상태로 유지됩니다. 잠시 후 다시 승인해 주세요.'
                  : err.code === 'BUDGET_NOT_ALLOCATED'
                    ? '결재 대기 상태로 유지됩니다. 해당 월 부서 예산 배정 후 다시 승인해 주세요.'
                    : '결재 대기 상태로 유지됩니다. 예산 이동 후 다시 승인해 주세요.'}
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
      key: 'open',
      width: 90,
      align: 'right',
      render: () => <Typography.Text type="secondary" style={{ fontSize: 13 }}>자세히 <RightOutlined /></Typography.Text>,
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
      <PageHeader title="결재함" description="부서원 지출결의를 확인하고 승인 또는 반려합니다." />

      <Card className="surface-card" styles={{ body: { padding: 0 } }}>
        <Flex justify="space-between" align="center" style={{ padding: '14px 20px' }} wrap gap={8}>
          <Segmented<ApprovalBox>
            value={box}
            onChange={(v) => {
              setBox(v)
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
            {box === 'PENDING' ? '최근 상신순 · 결의를 열어 내용을 확인한 뒤 승인·반려합니다' : '내가 승인·반려한 결의'}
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
            locale={{
              emptyText:
                box === 'PENDING' ? (
                  <Flex vertical align="center" gap={8} style={{ padding: '32px 0' }}>
                    <CheckCircleFilled style={{ fontSize: 32, color: colors.success }} />
                    <Typography.Text strong>결재할 결의가 없습니다</Typography.Text>
                    <Typography.Text type="secondary">새 결의가 상신되면 상단 알림에 표시됩니다.</Typography.Text>
                  </Flex>
                ) : (
                  <Empty description="처리한 결의가 없습니다" />
                ),
            }}
          />
        )}
      </Card>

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
              { key: 'entry', label: '전표', children: claim.entryNo ?? '승인 시 생성' },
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
      message.success(`결의 ${res.claimId}번이 반려되었습니다.`)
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
            { required: true, whitespace: true, message: '반려 사유를 입력해 주세요.' },
            { max: 500, message: '500자 이내로 입력해 주세요.' },
          ]}
          extra="작성자에게 그대로 표시됩니다."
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
