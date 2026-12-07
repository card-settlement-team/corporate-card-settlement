import { DeleteOutlined, EditOutlined, FileAddOutlined } from '@ant-design/icons'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { App, Button, Card, Descriptions, Drawer, Empty, Flex, Popconfirm, Segmented, Skeleton, Table, Tooltip, Typography } from 'antd'
import type { TableProps } from 'antd'
import { useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { cardKeys } from '../../api/cards'
import { claimKeys, deleteClaim, getClaim, getMyClaims } from '../../api/claims'
import { homeKeys } from '../../api/home'
import type { ClaimStatus, ClaimSummary } from '../../api/types'
import { colors } from '../../app/theme'
import { hasRole, useSession } from '../../auth/session'
import { ClaimDetailView } from '../../components/claims/ClaimDetailView'
import { ErrorAlert } from '../../components/ErrorAlert'
import { Money } from '../../components/Money'
import { PageHeader } from '../../components/PageHeader'
import { StatusTag } from '../../components/StatusTag'
import { CLAIM_STATUS } from '../../lib/codes'
import { errorMessage } from '../../lib/errors'
import { formatDateTime } from '../../lib/format'

// 내 결의 현황(기획서 6장, API-CLM-005·006·004)
// 작성 중 → 상신 → 승인/반려 → 전표 생성. 반려 사유를 보고 같은 결의를 고쳐 다시 상신한다.
// 삭제는 한 번도 상신하지 않은 작성 중 결의만(deletable, 서버가 다시 검사).
// 전표 상세는 재무 권한만 열 수 있어서, 직원에게는 전표번호만 보여 준다(팀 합의).

type Filter = 'ALL' | ClaimStatus

const FILTERS: { value: Filter; label: string }[] = [
  { value: 'ALL', label: '전체' },
  { value: 'DRAFT', label: '작성 중' },
  { value: 'SUBMITTED', label: '결재 중' },
  { value: 'REJECTED', label: '반려' },
  { value: 'APPROVED', label: '승인' },
]

export function MyClaimsPage() {
  const { message } = App.useApp()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const session = useSession()
  const isFinance = hasRole(session?.user, 'FINANCE')
  const [params, setParams] = useSearchParams()
  const [filter, setFilter] = useState<Filter>('ALL')
  const [page, setPage] = useState(1)
  const openId = params.get('open') ? Number(params.get('open')) : null

  const query = { status: filter === 'ALL' ? undefined : filter, page }
  const list = useQuery({ queryKey: claimKeys.my(query), queryFn: () => getMyClaims({ ...query, size: 20 }) })

  const setOpen = (id: number | null) => {
    const p = new URLSearchParams(params)
    if (id) p.set('open', String(id))
    else p.delete('open')
    setParams(p, { replace: true })
  }

  const remove = useMutation({
    mutationFn: deleteClaim,
    onSuccess: (_, claimId) => {
      message.success(`결의 ${claimId}번을 삭제했어요. 담았던 카드 내역은 다시 결의할 수 있어요.`)
      if (openId === claimId) setOpen(null)
      queryClient.invalidateQueries({ queryKey: claimKeys.all })
      queryClient.invalidateQueries({ queryKey: cardKeys.all })
      queryClient.invalidateQueries({ queryKey: homeKeys.summary })
    },
    onError: (err) => {
      message.error(errorMessage(err))
      queryClient.invalidateQueries({ queryKey: claimKeys.all })
    },
  })

  const entryCell = (entryNo: string | null, journalEntryId: number | null) => {
    if (!entryNo) return <Typography.Text type="secondary">-</Typography.Text>
    if (isFinance && journalEntryId) {
      return (
        <Button
          type="link"
          size="small"
          className="num"
          style={{ padding: 0 }}
          onClick={(e) => {
            e.stopPropagation()
            navigate(`/finance/journal-entries?entry=${journalEntryId}`)
          }}
        >
          {entryNo}
        </Button>
      )
    }
    return <span className="num">{entryNo}</span>
  }

  const actions = (r: { claimId: number; claimStatus: ClaimStatus; deletable: boolean }) => (
    <Flex gap={6} justify="flex-end" onClick={(e) => e.stopPropagation()}>
      {(r.claimStatus === 'DRAFT' || r.claimStatus === 'REJECTED') && (
        <Button size="small" icon={<EditOutlined />} onClick={() => navigate(`/my/claims/${r.claimId}/edit`)}>
          {r.claimStatus === 'REJECTED' ? '고쳐서 다시 올리기' : '이어서 작성'}
        </Button>
      )}
      {r.deletable && (
        <Popconfirm
          title={`결의 ${r.claimId}번을 삭제할까요?`}
          description="담았던 카드 내역은 다시 결의할 수 있어요."
          okText="삭제"
          okButtonProps={{ danger: true }}
          cancelText="취소"
          onConfirm={() => remove.mutate(r.claimId)}
        >
          <Button size="small" danger icon={<DeleteOutlined />} loading={remove.isPending && remove.variables === r.claimId} />
        </Popconfirm>
      )}
    </Flex>
  )

  const columns: TableProps<ClaimSummary>['columns'] = [
    { title: '결의', dataIndex: 'claimId', width: 80, render: (v: number) => <span className="num">{v}</span> },
    {
      title: '상태',
      dataIndex: 'claimStatus',
      width: 100,
      render: (v: ClaimStatus) => <StatusTag codes={CLAIM_STATUS} value={v} />,
    },
    {
      title: '내용',
      key: 'content',
      render: (_, r) => (
        <div>
          <span>카드 내역 {r.itemCount}건</span>
          {r.claimStatus === 'REJECTED' && r.lastRejectReason && (
            <div style={{ fontSize: 12, color: colors.danger }}>반려 사유: {r.lastRejectReason}</div>
          )}
        </div>
      ),
    },
    { title: '금액', dataIndex: 'totalAmount', align: 'right', width: 130, render: (v: number) => <Money value={v} strong /> },
    { title: '결재자', dataIndex: 'approverName', width: 100, render: (v: string | null) => v ?? <Typography.Text type="secondary">상신 전</Typography.Text> },
    {
      title: (
        <Tooltip title={isFinance ? '누르면 전표 상세로 가요' : '전표 상세는 재무 권한만 볼 수 있어요'}>전표</Tooltip>
      ),
      key: 'entry',
      width: 170,
      render: (_, r) => entryCell(r.entryNo, r.journalEntryId),
    },
    { title: '최근 변경', dataIndex: 'updatedAt', width: 140, render: (v: string) => <span className="num">{formatDateTime(v)}</span> },
    { title: '', key: 'actions', width: 190, align: 'right', render: (_, r) => actions(r) },
  ]

  return (
    <>
      <PageHeader
        title="내 결의 현황"
        description="작성 중 → 결재 중 → 승인·반려. 반려된 결의는 고쳐서 같은 번호로 다시 올려요."
        extra={
          <Button type="primary" icon={<FileAddOutlined />} onClick={() => navigate('/my/claims/new')}>
            지출결의 작성
          </Button>
        }
      />
      <Card className="surface-card" styles={{ body: { padding: 0 } }}>
        <div style={{ padding: '14px 20px' }}>
          <Segmented<Filter>
            value={filter}
            onChange={(v) => {
              setFilter(v)
              setPage(1)
            }}
            options={FILTERS}
          />
        </div>
        {list.isError ? (
          <div style={{ padding: 20 }}>
            <ErrorAlert error={list.error} />
          </div>
        ) : (
          <Table<ClaimSummary>
            rowKey="claimId"
            scroll={{ x: 1040 }}
            loading={list.isPending}
            dataSource={list.data?.items ?? []}
            columns={columns}
            onRow={(r) => ({ onClick: () => setOpen(r.claimId), style: { cursor: 'pointer' } })}
            rowClassName={(r) => (r.claimStatus === 'REJECTED' ? 'row-mismatch' : '')}
            pagination={{
              current: page,
              pageSize: 20,
              total: list.data?.totalCount ?? 0,
              onChange: setPage,
              hideOnSinglePage: true,
              showSizeChanger: false,
            }}
            locale={{
              emptyText: (
                <Empty description={filter === 'ALL' ? '아직 올린 결의가 없어요' : '해당하는 결의가 없어요'}>
                  {filter === 'ALL' && (
                    <Button type="primary" onClick={() => navigate('/my/claims/new')}>
                      첫 결의 작성
                    </Button>
                  )}
                </Empty>
              ),
            }}
          />
        )}
      </Card>

      <MyClaimDrawer
        claimId={openId}
        onClose={() => setOpen(null)}
        renderActions={(c) => actions({ claimId: c.claimId, claimStatus: c.claimStatus, deletable: c.deletable })}
        entryCell={entryCell}
      />
    </>
  )
}

function MyClaimDrawer({
  claimId,
  onClose,
  renderActions,
  entryCell,
}: {
  claimId: number | null
  onClose: () => void
  renderActions: (c: { claimId: number; claimStatus: ClaimStatus; deletable: boolean }) => React.ReactNode
  entryCell: (entryNo: string | null, journalEntryId: number | null) => React.ReactNode
}) {
  const detail = useQuery({
    queryKey: claimKeys.detail(claimId ?? 0),
    queryFn: () => getClaim(claimId!),
    enabled: claimId !== null,
  })
  const c = detail.data
  return (
    <Drawer
      open={claimId !== null}
      onClose={onClose}
      size={620}
      title={
        <Flex align="center" gap={10}>
          결의 {claimId}
          {c && <StatusTag codes={CLAIM_STATUS} value={c.claimStatus} />}
        </Flex>
      }
      footer={c ? renderActions(c) : undefined}
    >
      {detail.isPending ? (
        <Skeleton active paragraph={{ rows: 8 }} />
      ) : detail.isError ? (
        <ErrorAlert error={detail.error} />
      ) : c ? (
        <>
          <Descriptions
            size="small"
            column={2}
            style={{ marginBottom: 16 }}
            items={[
              { key: 'amount', label: '합계', children: <Money value={c.totalAmount} strong /> },
              { key: 'approver', label: '결재자', children: c.approver?.name ?? '상신 때 지정' },
              { key: 'entry', label: '전표', children: entryCell(c.entryNo, c.journalEntryId) },
              { key: 'updated', label: '최근 변경', children: formatDateTime(c.updatedAt) },
            ]}
          />
          <ClaimDetailView claim={c} />
        </>
      ) : null}
    </Drawer>
  )
}
