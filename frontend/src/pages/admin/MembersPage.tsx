import { ApartmentOutlined, CrownFilled, EditOutlined, InfoCircleOutlined, UserSwitchOutlined } from '@ant-design/icons'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Alert, App, Avatar, Button, Card, Checkbox, Col, Empty, Flex, Modal, Row, Select, Skeleton, Table, Tag, Tooltip, Typography } from 'antd'
import type { TableProps } from 'antd'
import { useState } from 'react'
import { adminKeys, getMembers, setDepartmentManager, updateMemberRoles } from '../../api/admin'
import { ApiError } from '../../api/client'
import { claimKeys } from '../../api/claims'
import { getDepartments, referenceKeys } from '../../api/reference'
import type { MemberAdminItem, Role } from '../../api/types'
import { colors } from '../../app/theme'
import { useSession } from '../../auth/session'
import { ErrorAlert } from '../../components/ErrorAlert'
import { PageHeader } from '../../components/PageHeader'
import { ROLE_LABEL } from '../../lib/codes'
import { errorMessage } from '../../lib/errors'

// 사용자·권한(기획서 2장·6장, API-ADM-001~003, COM-002)
// - 권한은 EMPLOYEE·FINANCE·ADMIN만 바꾼다. 결재자(APPROVER)는 저장하지 않고 부서장이면 서버가 계산한다(DEC-20).
// - 관리자는 자기 권한을 바꿀 수 없다(403 SELF_ROLE_CHANGE_NOT_ALLOWED).
// - 결재자는 조직도로 정한다: 결의는 작성자 부서의 부서장에게, 부서장 본인 결의는 상위 부서장에게 간다.
// - 메뉴는 로그인 때 받은 권한으로 그려서, 바뀐 권한은 다시 로그인하면 메뉴에 보인다(API 권한은 요청마다 바로 반영).

type EditableRole = Exclude<Role, 'APPROVER'>

const ROLE_COLOR: Record<Role, string> = { EMPLOYEE: 'default', APPROVER: 'purple', FINANCE: 'blue', ADMIN: 'volcano' }

export function MembersPage() {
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

  const columns: TableProps<MemberAdminItem>['columns'] = [
    {
      title: '이름',
      key: 'name',
      render: (_, m) => (
        <Flex align="center" gap={10}>
          <Avatar style={{ background: m.manager ? colors.violet : colors.primary }}>{m.name.slice(0, 1)}</Avatar>
          <div>
            <Flex align="center" gap={6}>
              <Typography.Text strong>{m.name}</Typography.Text>
              {m.memberId === myId && <Tag>나</Tag>}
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
      width: 130,
      align: 'right',
      render: (_, m) => (
        <Tooltip title={m.memberId === myId ? '본인 권한은 바꿀 수 없어요' : undefined}>
          <Button size="small" icon={<EditOutlined />} disabled={m.memberId === myId} onClick={() => setRoleTarget(m)}>
            권한 변경
          </Button>
        </Tooltip>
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
                scroll={{ x: 640 }}
                pagination={{ pageSize: 20, hideOnSinglePage: true, showSizeChanger: false }}
                locale={{ emptyText: <Empty description="사용자가 없어요" /> }}
              />
            )}
          </Card>
        </Col>
      </Row>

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
