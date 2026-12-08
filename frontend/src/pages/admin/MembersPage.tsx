import {
  ApartmentOutlined,
  AuditOutlined,
  CrownFilled,
  EditOutlined,
  InfoCircleOutlined,
  LockOutlined,
  UnlockOutlined,
  UserSwitchOutlined,
} from '@ant-design/icons'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  Alert,
  App,
  Avatar,
  Button,
  Card,
  Checkbox,
  Col,
  Empty,
  Flex,
  Modal,
  Popconfirm,
  Row,
  Segmented,
  Select,
  Skeleton,
  Table,
  Tag,
  Tooltip,
  Typography,
} from 'antd'
import type { TableProps } from 'antd'
import { useState } from 'react'
import { adminKeys, getAuditHistories, getMembers, setDepartmentManager, unlockMember, updateMemberRoles } from '../../api/admin'
import { ApiError } from '../../api/client'
import { claimKeys } from '../../api/claims'
import { getDepartments, referenceKeys } from '../../api/reference'
import type { MemberAdminItem, MemberAuditEvent, MemberAuditHistory, Role } from '../../api/types'
import { colors } from '../../app/theme'
import { useSession } from '../../auth/session'
import { ErrorAlert } from '../../components/ErrorAlert'
import { PageHeader } from '../../components/PageHeader'
import { StatusTag } from '../../components/StatusTag'
import { MEMBER_AUDIT_EVENT, ROLE_LABEL } from '../../lib/codes'
import { errorMessage } from '../../lib/errors'
import { formatDateTime } from '../../lib/format'

// 사용자·권한(기획서 2장·6장, API-ADM-001~003, COM-002)
// - 권한은 EMPLOYEE·FINANCE·ADMIN만 바꾼다. 결재자(APPROVER)는 저장하지 않고 부서장이면 서버가 계산한다(DEC-20).
// - 관리자는 자기 권한을 바꿀 수 없다(403 SELF_ROLE_CHANGE_NOT_ALLOWED).
// - 결재자는 조직도로 정한다: 결의는 작성자 부서의 부서장에게, 부서장 본인 결의는 상위 부서장에게 간다.
// - 메뉴는 로그인 때 받은 권한으로 그려서, 바뀐 권한은 다시 로그인하면 메뉴에 보인다(API 권한은 요청마다 바로 반영).
// - 로그인 5회 실패로 잠긴 계정은 여기서 푼다(API-ADM-004). 권한 변경·부서장 지정·잠금·해제는 감사 이력에 남는다(API-ADM-005, DEC-47).
//   V8 전 서버는 locked를 보내지 않아 잠금 표시·버튼이 보이지 않는다.

type EditableRole = Exclude<Role, 'APPROVER'>

const ROLE_COLOR: Record<Role, string> = { EMPLOYEE: 'default', APPROVER: 'purple', FINANCE: 'blue', ADMIN: 'volcano' }

export function MembersPage() {
  const { message } = App.useApp()
  const queryClient = useQueryClient()
  const session = useSession()
  const myId = session?.user.id
  const [dept, setDept] = useState<string | undefined>()
  const [roleTarget, setRoleTarget] = useState<MemberAdminItem | null>(null)
  const [managerDept, setManagerDept] = useState<string | null>(null)

  const departments = useQuery({ queryKey: referenceKeys.departments, queryFn: getDepartments })
  // 조직도에 부서장·인원을 보여 주려고 전체 사용자를 한 번에 받는다(초기 데이터 20명 정도)
  const all = useQuery({ queryKey: adminKeys.members(), queryFn: () => getMembers({ size: 100 }) })
  const members = all.data?.items ?? []
  const rows = dept ? members.filter((m) => m.departmentCode === dept) : members
  const deptName = (code: string) => departments.data?.find((d) => d.departmentCode === code)?.departmentName ?? code
  const lockedCount = members.filter((m) => m.locked).length

  const unlock = useMutation({
    mutationFn: (m: MemberAdminItem) => unlockMember(m.memberId),
    onSuccess: (_, m) => {
      message.success(`${m.name}님의 잠금을 풀었어요. 이제 다시 로그인할 수 있어요.`)
      queryClient.invalidateQueries({ queryKey: adminKeys.all })
    },
    onError: (err) => {
      // 409 ACCOUNT_NOT_LOCKED: 이미 풀렸음(두 번 누름·다른 관리자). 목록을 다시 받는다
      message.error(errorMessage(err))
      queryClient.invalidateQueries({ queryKey: adminKeys.all })
    },
  })

  const columns: TableProps<MemberAdminItem>['columns'] = [
    {
      title: '이름',
      key: 'name',
      render: (_, m) => (
        <Flex align="center" gap={10}>
          <Avatar style={{ background: m.manager ? colors.violet : colors.primary }}>{m.name.slice(0, 1)}</Avatar>
          <div>
            <Flex align="center" gap={6} wrap>
              <Typography.Text strong>{m.name}</Typography.Text>
              {m.memberId === myId && <Tag>나</Tag>}
              {m.locked ? (
                <Tag color="error" icon={<LockOutlined />}>
                  잠김
                </Tag>
              ) : m.loginFailCount ? (
                <Tooltip title="연속 로그인 실패 횟수. 5회가 되면 잠겨요.">
                  <Tag color="warning">실패 {m.loginFailCount}회</Tag>
                </Tooltip>
              ) : null}
            </Flex>
            <div className="num" style={{ fontSize: 12, color: colors.muted }}>
              {m.loginId}
            </div>
          </div>
        </Flex>
      ),
    },
    {
      title: '부서 · 직책',
      key: 'dept',
      render: (_, m) => (
        <div>
          {deptName(m.departmentCode)}
          <div style={{ fontSize: 12, color: colors.muted }}>
            {m.position}
            {m.manager && (
              <Tag color="purple" icon={<CrownFilled />} style={{ marginLeft: 6 }}>
                부서장
              </Tag>
            )}
          </div>
        </div>
      ),
    },
    {
      title: '권한',
      dataIndex: 'roles',
      render: (roles: Role[]) => (
        <Flex gap={4} wrap>
          {roles.map((r) =>
            r === 'APPROVER' ? (
              <Tooltip key={r} title="부서장이라 자동으로 붙은 권한이에요. 부서장을 바꾸면 따라 바뀌어요.">
                <Tag color={ROLE_COLOR[r]}>{ROLE_LABEL[r]} · 자동</Tag>
              </Tooltip>
            ) : (
              <Tag key={r} color={ROLE_COLOR[r]}>
                {ROLE_LABEL[r]}
              </Tag>
            ),
          )}
        </Flex>
      ),
    },
    {
      title: '',
      key: 'action',
      width: 220,
      align: 'right',
      render: (_, m) => (
        <Flex gap={6} justify="flex-end">
          {m.locked && (
            <Popconfirm
              title={`${m.name}님의 잠금을 풀까요?`}
              description="본인 확인을 마쳤는지 먼저 확인해 주세요. 실패 횟수도 0으로 돌아가요."
              okText="잠금 해제"
              cancelText="취소"
              onConfirm={() => unlock.mutate(m)}
            >
              <Button size="small" danger icon={<UnlockOutlined />} loading={unlock.isPending && unlock.variables?.memberId === m.memberId}>
                잠금 해제
              </Button>
            </Popconfirm>
          )}
          <Tooltip title={m.memberId === myId ? '본인 권한은 바꿀 수 없어요' : undefined}>
            <Button size="small" icon={<EditOutlined />} disabled={m.memberId === myId} onClick={() => setRoleTarget(m)}>
              권한 변경
            </Button>
          </Tooltip>
        </Flex>
      ),
    },
  ]

  return (
    <>
      <PageHeader title="사용자·권한" description="부서장을 지정하면 결재자가 정해지고, 재무·관리자 권한은 여기서 줘요." />
      <Alert
        type="info"
        showIcon
        icon={<InfoCircleOutlined />}
        style={{ marginBottom: 16 }}
        title="권한을 바꾸면 서버는 바로 반영하고, 메뉴는 그 사람이 다시 로그인하면 바뀌어요."
        description="결재자는 따로 주는 권한이 아니에요. 부서장이면 자동으로 결재자가 되고, 결의는 작성자 부서의 부서장에게 가요."
      />
      {lockedCount > 0 && (
        <Alert
          type="warning"
          showIcon
          icon={<LockOutlined />}
          style={{ marginBottom: 16 }}
          title={`로그인 5회 실패로 잠긴 계정이 ${lockedCount}명 있어요.`}
          description="본인에게 확인한 뒤 [잠금 해제]를 눌러 주세요. 잠금과 해제는 감사 이력에 남아요."
        />
      )}

      <Row gutter={[16, 16]}>
        <Col xs={24} xl={8}>
          <Card
            className="surface-card"
            title={
              <Flex align="center" gap={8}>
                <ApartmentOutlined style={{ color: colors.primary }} /> 조직도
              </Flex>
            }
            styles={{ body: { padding: 8 } }}
          >
            {departments.isPending || all.isPending ? (
              <Skeleton active />
            ) : departments.isError ? (
              <ErrorAlert error={departments.error} />
            ) : (
              <Flex vertical gap={4}>
                <DeptRow label="전체" count={members.length} active={!dept} onClick={() => setDept(undefined)} />
                {departments.data.map((d) => {
                  const inDept = members.filter((m) => m.departmentCode === d.departmentCode)
                  const manager = inDept.find((m) => m.manager)
                  return (
                    <DeptRow
                      key={d.departmentCode}
                      label={d.departmentName}
                      indent={!!d.parentDepartmentCode}
                      count={inDept.length}
                      active={dept === d.departmentCode}
                      onClick={() => setDept(d.departmentCode)}
                      sub={
                        manager ? (
                          <span>
                            <CrownFilled style={{ color: colors.violet }} /> {manager.name} {manager.position}
                          </span>
                        ) : (
                          <span style={{ color: colors.danger }}>부서장 없음 · 결의를 상신할 수 없어요</span>
                        )
                      }
                      action={
                        <Button size="small" icon={<UserSwitchOutlined />} onClick={() => setManagerDept(d.departmentCode)}>
                          부서장 지정
                        </Button>
                      }
                    />
                  )
                })}
              </Flex>
            )}
          </Card>
        </Col>
        <Col xs={24} xl={16}>
          <Card
            className="surface-card"
            title={dept ? `${deptName(dept)} 사용자` : '전체 사용자'}
            extra={<Typography.Text type="secondary">{rows.length}명</Typography.Text>}
            styles={{ body: { padding: 0 } }}
          >
            {all.isError ? (
              <div style={{ padding: 20 }}>
                <ErrorAlert error={all.error} />
              </div>
            ) : (
              <Table<MemberAdminItem>
                rowKey="memberId"
                loading={all.isPending}
                dataSource={rows}
                columns={columns}
                scroll={{ x: 720 }}
                rowClassName={(m) => (m.locked ? 'row-mismatch' : '')}
                pagination={{ pageSize: 20, hideOnSinglePage: true, showSizeChanger: false }}
                locale={{ emptyText: <Empty description="사용자가 없어요" /> }}
              />
            )}
          </Card>
        </Col>
      </Row>

      <AuditCard members={members} deptName={deptName} />

      {roleTarget && <RoleModal member={roleTarget} onClose={() => setRoleTarget(null)} />}
      {managerDept && (
        <ManagerModal
          departmentCode={managerDept}
          departmentName={deptName(managerDept)}
          candidates={members.filter((m) => m.departmentCode === managerDept)}
          onClose={() => setManagerDept(null)}
        />
      )}
    </>
  )
}

function DeptRow({
  label,
  count,
  active,
  onClick,
  sub,
  action,
  indent,
}: {
  label: string
  count: number
  active: boolean
  onClick: () => void
  sub?: React.ReactNode
  action?: React.ReactNode
  indent?: boolean
}) {
  return (
    <Flex
      align="center"
      justify="space-between"
      gap={8}
      onClick={onClick}
      style={{
        padding: '10px 12px',
        paddingLeft: indent ? 28 : 12,
        borderRadius: 8,
        cursor: 'pointer',
        background: active ? colors.primarySoft : undefined,
      }}
    >
      <div style={{ minWidth: 0 }}>
        <Typography.Text strong={active}>
          {label} <span style={{ color: colors.muted, fontWeight: 400 }}>{count}명</span>
        </Typography.Text>
        {sub && <div style={{ fontSize: 12, color: colors.muted }}>{sub}</div>}
      </div>
      {action && <div onClick={(e) => e.stopPropagation()}>{action}</div>}
    </Flex>
  )
}

// ── 감사 이력(API-ADM-005) ───────────────────────────

type AuditFilter = 'ALL' | MemberAuditEvent

function AuditCard({ members, deptName }: { members: MemberAdminItem[]; deptName: (code: string) => string }) {
  const [filter, setFilter] = useState<AuditFilter>('ALL')
  const [page, setPage] = useState(1)
  const query = { eventType: filter === 'ALL' ? undefined : filter, page, size: 10 }
  const list = useQuery({ queryKey: adminKeys.audits(query), queryFn: () => getAuditHistories(query) })

  const memberName = (id: string | null) => {
    if (!id) return '없음'
    const m = members.find((x) => String(x.memberId) === id)
    return m ? m.name : `사용자 ${id}`
  }
  const roleText = (v: string | null) =>
    v
      ? v
          .split(',')
          .filter(Boolean)
          .map((r) => ROLE_LABEL[r as Role] ?? r)
          .join(', ')
      : '-'
  const lockText = (v: string | null) => (v === 'LOCKED' ? '잠김' : v === 'UNLOCKED' ? '풀림' : (v ?? '-'))

  const change = (h: MemberAuditHistory) => {
    if (h.eventType === 'ROLE_CHANGE') return `${roleText(h.beforeValue)} → ${roleText(h.afterValue)}`
    if (h.eventType === 'MANAGER_CHANGE') {
      return `${h.departmentCode ? deptName(h.departmentCode) : ''} 부서장 ${memberName(h.beforeValue)} → ${memberName(h.afterValue)}`
    }
    return `${lockText(h.beforeValue)} → ${lockText(h.afterValue)}`
  }

  const columns: TableProps<MemberAuditHistory>['columns'] = [
    { title: '시각', dataIndex: 'occurredAt', width: 150, render: (v: string) => <span className="num">{formatDateTime(v)}</span> },
    {
      title: '구분',
      dataIndex: 'eventType',
      width: 110,
      render: (v: MemberAuditEvent) => <StatusTag codes={MEMBER_AUDIT_EVENT} value={v} />,
    },
    {
      title: '대상',
      key: 'target',
      width: 150,
      render: (_, h) => (
        <div>
          {h.targetName}
          <div className="num" style={{ fontSize: 12, color: colors.muted }}>
            {h.targetLoginId}
          </div>
        </div>
      ),
    },
    { title: '변경 내용', key: 'change', render: (_, h) => change(h) },
    {
      title: '작업자',
      dataIndex: 'actorLoginId',
      width: 130,
      render: (v: string) =>
        v === 'SYSTEM' ? (
          <Tooltip title="로그인 5회 실패로 시스템이 잠금">
            <Tag>시스템</Tag>
          </Tooltip>
        ) : (
          <span className="num">{v}</span>
        ),
    },
  ]

  return (
    <Card
      className="surface-card"
      style={{ marginTop: 16 }}
      title={
        <Flex align="center" gap={8}>
          <AuditOutlined style={{ color: colors.primary }} /> 감사 이력
        </Flex>
      }
      extra={
        <Segmented<AuditFilter>
          size="small"
          value={filter}
          onChange={(v) => {
            setFilter(v)
            setPage(1)
          }}
          options={[
            { value: 'ALL', label: '전체' },
            ...(Object.keys(MEMBER_AUDIT_EVENT) as MemberAuditEvent[]).map((k) => ({ value: k, label: MEMBER_AUDIT_EVENT[k].label })),
          ]}
        />
      }
      styles={{ body: { padding: 0 } }}
    >
      {list.isError ? (
        <div style={{ padding: 20 }}>
          <ErrorAlert error={list.error} />
        </div>
      ) : (
        <Table<MemberAuditHistory>
          rowKey="auditHistoryId"
          size="middle"
          loading={list.isPending}
          dataSource={list.data?.items ?? []}
          columns={columns}
          scroll={{ x: 720 }}
          pagination={{
            current: page,
            pageSize: 10,
            total: list.data?.totalCount ?? 0,
            onChange: setPage,
            hideOnSinglePage: true,
            showSizeChanger: false,
          }}
          locale={{ emptyText: <Empty description="남은 이력이 없어요" /> }}
        />
      )}
      <Typography.Paragraph type="secondary" style={{ fontSize: 12, margin: '12px 20px' }}>
        감사 이력은 고치거나 지울 수 없는 기록이에요(앱 계정은 조회·추가만). 비밀번호는 어디에도 남기지 않아요.
      </Typography.Paragraph>
    </Card>
  )
}

// ── 권한 변경 ───────────────────────────────────────

function RoleModal({ member, onClose }: { member: MemberAdminItem; onClose: () => void }) {
  const { message } = App.useApp()
  const queryClient = useQueryClient()
  const [roles, setRoles] = useState<EditableRole[]>(
    member.roles.filter((r): r is EditableRole => r !== 'APPROVER'),
  )
  const save = useMutation({
    mutationFn: () => updateMemberRoles(member.memberId, roles),
    onSuccess: () => {
      message.success(`${member.name}님의 권한을 바꿨어요. 메뉴는 다시 로그인하면 바뀌어요.`)
      queryClient.invalidateQueries({ queryKey: adminKeys.all })
      onClose()
    },
  })
  const fieldError =
    save.error instanceof ApiError ? save.error.fieldErrors.find((f) => f.field === 'roles')?.message : undefined

  return (
    <Modal
      open
      title={`${member.name}님 권한 변경`}
      okText="저장"
      cancelText="취소"
      okButtonProps={{ loading: save.isPending }}
      onOk={() => save.mutate()}
      onCancel={onClose}
    >
      <Flex vertical gap={12} style={{ margin: '8px 0' }}>
        <Checkbox checked disabled>
          <b>직원</b> <span style={{ color: colors.muted }}>· 모든 사용자 기본 권한</span>
        </Checkbox>
        {(['FINANCE', 'ADMIN'] as const).map((r) => (
          <Checkbox
            key={r}
            checked={roles.includes(r)}
            onChange={(e) => setRoles((prev) => (e.target.checked ? [...prev, r] : prev.filter((x) => x !== r)))}
          >
            <b>{ROLE_LABEL[r]}</b>{' '}
            <span style={{ color: colors.muted }}>
              {r === 'FINANCE' ? '· 전표 조회, 월 마감, 대사, 카드 대금 이체' : '· 사용자·권한, 외부 시스템 제어판'}
            </span>
          </Checkbox>
        ))}
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          <CrownFilled style={{ color: colors.violet }} /> 결재자는 여기서 주지 않아요.
          {member.manager ? ' 이 사람은 부서장이라 결재자예요.' : ' 부서장으로 지정하면 결재자가 돼요.'}
        </Typography.Text>
      </Flex>
      {fieldError && <Alert type="error" showIcon title={fieldError} />}
      {save.error && !fieldError ? <ErrorAlert error={save.error} /> : null}
    </Modal>
  )
}

// ── 부서장 지정 ─────────────────────────────────────

function ManagerModal({
  departmentCode,
  departmentName,
  candidates,
  onClose,
}: {
  departmentCode: string
  departmentName: string
  candidates: MemberAdminItem[]
  onClose: () => void
}) {
  const { message } = App.useApp()
  const queryClient = useQueryClient()
  const current = candidates.find((m) => m.manager)
  const [memberId, setMemberId] = useState<number | undefined>(current?.memberId)
  const save = useMutation({
    mutationFn: () => setDepartmentManager(departmentCode, memberId!),
    onSuccess: () => {
      const name = candidates.find((m) => m.memberId === memberId)?.name
      message.success(`${departmentName} 부서장을 ${name}님으로 지정했어요. 이제 이 부서 결의는 ${name}님에게 가요.`)
      queryClient.invalidateQueries({ queryKey: adminKeys.all })
      // 결의 작성 화면의 예상 결재자도 바뀐다
      queryClient.invalidateQueries({ queryKey: claimKeys.approverPreview })
      onClose()
    },
    onError: (err) => message.error(errorMessage(err)),
  })

  return (
    <Modal
      open
      title={`${departmentName} 부서장 지정`}
      okText="지정"
      cancelText="취소"
      okButtonProps={{ loading: save.isPending, disabled: !memberId || memberId === current?.memberId }}
      onOk={() => save.mutate()}
      onCancel={onClose}
    >
      <Typography.Paragraph type="secondary">
        부서장은 이 부서 결의의 결재자가 돼요. 이미 상신된 결의의 결재자는 바뀌지 않아요(상신 때 정해짐).
      </Typography.Paragraph>
      {candidates.length === 0 ? (
        <Empty description="이 부서에 소속된 사용자가 없어요" />
      ) : (
        <Select
          style={{ width: '100%' }}
          value={memberId}
          onChange={setMemberId}
          placeholder="부서원 선택"
          options={candidates.map((m) => ({
            value: m.memberId,
            label: `${m.name} · ${m.position}${m.manager ? ' (현재 부서장)' : ''}`,
          }))}
        />
      )}
    </Modal>
  )
}
