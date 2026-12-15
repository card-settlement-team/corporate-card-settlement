import {
  DeleteOutlined,
  InfoCircleOutlined,
  PlusOutlined,
  SaveOutlined,
  SendOutlined,
} from '@ant-design/icons'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import {
  Alert,
  App,
  Button,
  Card,
  Col,
  DatePicker,
  Divider,
  Empty,
  Flex,
  Form,
  Input,
  InputNumber,
  Result,
  Row,
  Select,
  Skeleton,
  Table,
  Tag,
  Tooltip,
  Typography,
} from 'antd'
import type { FormInstance, TableProps } from 'antd'
import dayjs, { type Dayjs } from 'dayjs'
import { useEffect, useRef, useState, type ReactNode } from 'react'
import { useLocation, useNavigate, useParams } from 'react-router-dom'
import { getMyCardTransactions, cardKeys } from '../../api/cards'
import { claimKeys, createClaim, getApproverPreview, getClaim, submitClaim, updateClaim } from '../../api/claims'
import { ApiError } from '../../api/client'
import { homeKeys } from '../../api/home'
import { getAccountCodes, getDepartments, referenceKeys, REFERENCE_STALE_MS } from '../../api/reference'
import type { CardTransaction, ClaimDetail, ClaimRequest } from '../../api/types'
import { colors } from '../../app/theme'
import { ErrorAlert } from '../../components/ErrorAlert'
import { Money } from '../../components/Money'
import { PageHeader } from '../../components/PageHeader'
import { toFormFields } from '../../lib/errors'
import { formatDateTime, formatMonth } from '../../lib/format'
import { useIdempotencyKey } from '../../lib/idempotency'
import { PURPOSE_PRESETS, type PurposePreset } from '../../lib/purposes'
import { useSession } from '../../auth/session'
import { ApprovalLine } from '../../components/claims/ApprovalLine'
import { StatusTag } from '../../components/StatusTag'
import { CLAIM_STATUS } from '../../lib/codes'
import type { ClaimPrefill } from '../my/CardTransactionsPage'

// 지출결의 작성(기획서 6장, API-CLM-001·002·003·007)
// - 한 결의에는 같은 달 카드 내역만(DEC-30): 월을 고르고 그 달 내역만 보여 준다.
// - 취소된 카드 내역은 고를 수 없다(DEC-03).
// - 배부 기본값은 카드 소속 부서 100%, [배부 나누기]로 부서 추가(정수 %, 합계 100).
// - 클릭 세 번 안에 상신: 내역 체크 → 용도 입력 → [상신].
// - 같은 화면으로 작성 중(DRAFT)·반려(REJECTED) 결의를 고쳐 다시 상신한다(/my/claims/:claimId/edit).
//   반려된 결의를 고치면 DRAFT가 되고, 같은 결의 ID로 다시 상신한다(팀 합의 11/27).
// - 카드 사용 내역 화면에서 고른 내역을 넘겨받아 미리 선택해 둔다.

interface ItemValue {
  cardTransactionId: number
  accountCode?: string
  purpose?: string
}

interface AllocationValue {
  departmentCode?: string
  rate?: number
}

/** antd setFields 인자 타입(서버 오류 경로를 그대로 넘긴다) */
type FieldsArg = Parameters<FormInstance<FormValues>['setFields']>[0]

interface FormValues {
  items: ItemValue[]
  allocations: AllocationValue[]
}

function monthRange(month: Dayjs) {
  const start = month.startOf('month')
  const end = month.endOf('month')
  const today = dayjs()
  return {
    from: start.format('YYYY-MM-DD'),
    to: (end.isAfter(today) ? today : end).format('YYYY-MM-DD'),
  }
}

/** /my/claims/:claimId/edit */
export function ClaimEditPage() {
  const { claimId } = useParams()
  return <ClaimCreatePage key={claimId} editClaimId={Number(claimId)} />
}

export function ClaimCreatePage({ editClaimId }: { editClaimId?: number } = {}) {
  const { message, modal } = App.useApp()
  const session = useSession()
  const navigate = useNavigate()
  const location = useLocation()
  const queryClient = useQueryClient()
  const [form] = Form.useForm<FormValues>()
  const prefill = (location.state as { prefill?: ClaimPrefill } | null)?.prefill
  const isEdit = editClaimId !== undefined

  const [month, setMonth] = useState<Dayjs>(() => (prefill ? dayjs(`${prefill.month}-01`) : dayjs().subtract(1, 'month').startOf('month')))
  const [selected, setSelected] = useState<CardTransaction[]>([])
  const [claimId, setClaimId] = useState<number | null>(editClaimId ?? null)
  // 수정 모드에서 사용자가 월을 직접 바꿨는지(안 바꿨으면 결의의 달을 보여 준다)
  const [monthTouched, setMonthTouched] = useState(false)
  const initialized = useRef(false)
  const [savedAt, setSavedAt] = useState<string | null>(null)
  const [busy, setBusy] = useState<'save' | 'submit' | null>(null)
  const [actionError, setActionError] = useState<unknown>(null)
  const [submitted, setSubmitted] = useState<ClaimDetail | null>(null)

  // 화면이 열릴 때 키를 만들고, 성공하거나 내용을 고쳐야 하는 오류면 새로 만든다.
  const createKey = useIdempotencyKey()
  const submitKey = useIdempotencyKey()

  // 고칠 결의(수정 모드)
  const editing = useQuery({
    queryKey: claimKeys.detail(editClaimId ?? 0),
    queryFn: () => getClaim(editClaimId!),
    enabled: isEdit,
  })
  const editClaim = editing.data
  const editMonth = editClaim?.items[0] ? dayjs(editClaim.items[0].transactedAt).startOf('month') : null
  const effectiveMonth = isEdit && editMonth && !monthTouched ? editMonth : month

  const range = monthRange(effectiveMonth)
  // 수정 모드에서는 이 결의에 담긴 내역도 보여야 하므로 담긴 것까지 받아서 거른다
  const query = { ...range, claimed: isEdit ? undefined : false, page: 1, size: 100 }
  const transactions = useQuery({
    queryKey: cardKeys.my(query),
    queryFn: () => getMyCardTransactions(query),
    enabled: !isEdit || !!editClaim,
  })
  const accountCodes = useQuery({
    queryKey: referenceKeys.accountCodes,
    queryFn: () => getAccountCodes(),
    staleTime: REFERENCE_STALE_MS,
  })
  const departments = useQuery({
    queryKey: referenceKeys.departments,
    queryFn: getDepartments,
    staleTime: REFERENCE_STALE_MS,
  })
  const approver = useQuery({ queryKey: claimKeys.approverPreview, queryFn: getApproverPreview })

  const items = Form.useWatch('items', form) ?? []
  const allocations = Form.useWatch('allocations', form) ?? []
  const totalAmount = selected.reduce((sum, t) => sum + t.totalAmount, 0)
  const rateSum = allocations.reduce((sum, a) => sum + (a?.rate ?? 0), 0)
  const deptOptions = (departments.data ?? []).map((d) => ({ value: d.departmentCode, label: d.departmentName }))
  const accountOptions = (accountCodes.data ?? []).map((a) => ({
    value: a.accountCode,
    label: `${a.accountName} (${a.accountCode})`,
  }))

  // 선택한 내역이 바뀌면 항목 입력값을 맞춘다(이미 적은 용도는 유지).
  useEffect(() => {
    const prev = new Map((form.getFieldValue('items') as ItemValue[] | undefined)?.map((i) => [i.cardTransactionId, i]))
    form.setFieldValue(
      'items',
      selected.map((t) => prev.get(t.cardTransactionId) ?? { cardTransactionId: t.cardTransactionId }),
    )
    // 처음 내역을 고르면 배부 기본값: 카드 소속 부서 100%
    const currentAlloc = (form.getFieldValue('allocations') as AllocationValue[] | undefined) ?? []
    if (selected.length > 0 && currentAlloc.length === 0) {
      form.setFieldValue('allocations', [{ departmentCode: selected[0].departmentCode, rate: 100 }])
    }
    if (selected.length === 0) form.setFieldValue('allocations', [])
  }, [selected, form])

  // 처음 한 번: 수정할 결의의 내역·입력값, 또는 카드 사용 내역에서 넘겨받은 선택을 채운다
  useEffect(() => {
    if (initialized.current || !transactions.data) return
    const rowsNow = transactions.data.items
    if (isEdit) {
      if (!editClaim) return
      initialized.current = true
      form.setFieldsValue({
        items: editClaim.items.map((i) => ({
          cardTransactionId: i.cardTransactionId,
          accountCode: i.accountCode ?? undefined,
          purpose: i.purpose ?? undefined,
        })),
        allocations: editClaim.allocations.map((a) => ({ departmentCode: a.departmentCode, rate: a.rate })),
      })
      const ids = new Set(editClaim.items.map((i) => i.cardTransactionId))
      // oxlint-disable-next-line react/set-state-in-effect -- 서버에서 받은 결의로 처음 한 번 맞춘다
      setSelected(rowsNow.filter((t) => ids.has(t.cardTransactionId)))
      setSavedAt(editClaim.updatedAt)
    } else if (prefill?.cardTransactionIds.length) {
      initialized.current = true
      const ids = new Set(prefill.cardTransactionIds)
      setSelected(rowsNow.filter((t) => ids.has(t.cardTransactionId) && !t.canceled))
    }
  }, [transactions.data, editClaim, isEdit, prefill, form])

  const changeMonth = (value: Dayjs | null) => {
    if (!value) return
    // 다른 달 내역은 같이 담을 수 없으므로 선택을 비운다
    setMonthTouched(true)
    setMonth(value.startOf('month'))
    setSelected([])
  }

  /** 자주 쓰는 용도를 고르면 용도와 연결된 계정과목을 같이 채운다 */
  const applyPreset = (index: number, preset: PurposePreset) => {
    form.setFields([
      { name: ['items', index, 'purpose'], value: preset.purpose, errors: [] },
      { name: ['items', index, 'accountCode'], value: preset.accountCode, errors: [] },
    ] as FieldsArg)
  }

  /** 첫 번째 내역의 계정과목·용도를 비어 있는 나머지 내역에 채운다(여러 건을 같은 용도로 쓸 때) */
  const copyFirstToRest = () => {
    const current = (form.getFieldValue('items') as ItemValue[]) ?? []
    const first = current[0]
    if (!first) return
    const fields: { name: (string | number)[]; value: string | undefined; errors: string[] }[] = []
    current.slice(1).forEach((item, i) => {
      if (!item.accountCode && first.accountCode)
        fields.push({ name: ['items', i + 1, 'accountCode'], value: first.accountCode, errors: [] })
      if (!item.purpose?.trim() && first.purpose)
        fields.push({ name: ['items', i + 1, 'purpose'], value: first.purpose, errors: [] })
    })
    form.setFields(fields as FieldsArg)
  }

  const toRequest = (values: FormValues): ClaimRequest => ({
    items: (values.items ?? []).map((i) => ({
      cardTransactionId: i.cardTransactionId,
      accountCode: i.accountCode || undefined,
      purpose: i.purpose?.trim() || undefined,
    })),
    allocations: (values.allocations ?? [])
      .filter((a) => a.departmentCode)
      .map((a) => ({ departmentCode: a.departmentCode!, rate: a.rate ?? 0 })),
  })

  /** 결의가 없으면 생성(멱등키), 있으면 수정 */
  const saveDraft = async (values: FormValues): Promise<ClaimDetail> => {
    const body = toRequest(values)
    if (claimId) return updateClaim(claimId, body)
    try {
      const res = await createClaim(body, createKey.key)
      createKey.settle()
      setClaimId(res.claimId)
      return res
    } catch (err) {
      createKey.settle(err)
      throw err
    }
  }

  const showServerError = (err: unknown) => {
    const fields = toFormFields(err)
    if (fields.length > 0) form.setFields(fields as FieldsArg)
    setActionError(err)
  }

  const handleSave = async () => {
    setActionError(null)
    setBusy('save')
    try {
      const res = await saveDraft(form.getFieldsValue(true))
      setSavedAt(res.updatedAt)
      message.success('임시 저장되었습니다.')
      queryClient.invalidateQueries({ queryKey: homeKeys.summary })
    } catch (err) {
      showServerError(err)
    } finally {
      setBusy(null)
    }
  }

  /** 상신 전 화면 검사: 용도·계정과목 필수, 배부 합계 100 */
  const validateForSubmit = (values: FormValues): boolean => {
    const fields: { name: (string | number)[]; errors: string[] }[] = []
    ;(values.items ?? []).forEach((item, i) => {
      if (!item.accountCode) fields.push({ name: ['items', i, 'accountCode'], errors: ['계정과목을 선택해 주세요.'] })
      if (!item.purpose?.trim()) fields.push({ name: ['items', i, 'purpose'], errors: ['용도를 입력해 주세요.'] })
    })
    ;(values.allocations ?? []).forEach((a, i) => {
      if (!a.departmentCode) fields.push({ name: ['allocations', i, 'departmentCode'], errors: ['부서를 선택해 주세요.'] })
    })
    if (fields.length > 0) {
      form.setFields(fields as FieldsArg)
      return false
    }
    return true
  }

  /** 상신 전 확인창: 결재자와 금액을 한 번 더 보여 준다 */
  const handleSubmit = () => {
    setActionError(null)
    const values = form.getFieldsValue(true) as FormValues
    if (!validateForSubmit(values)) return
    if (rateSum !== 100) return
    const row = (label: string, value: ReactNode) => (
      <Flex justify="space-between" style={{ padding: '4px 0' }}>
        <Typography.Text type="secondary">{label}</Typography.Text>
        <span>{value}</span>
      </Flex>
    )
    modal.confirm({
      title: '결의를 상신하시겠습니까?',
      icon: <SendOutlined style={{ color: colors.primary }} />,
      content: (
        <div style={{ marginTop: 8 }}>
          {row('결재자', approverInfo ? `${approverInfo.name}${approverInfo.position ? ` ${approverInfo.position}` : ''}` : '-')}
          {row('대상 월', formatMonth(effectiveMonth.format('YYYY-MM')))}
          {row('내역', `${selected.length}건`)}
          {row('합계', <Money value={totalAmount} strong />)}
        </div>
      ),
      okText: '상신',
      cancelText: '취소',
      onOk: () => doSubmit(values),
    })
  }

  const doSubmit = async (values: FormValues) => {
    setBusy('submit')
    try {
      const draft = await saveDraft(values)
      let res: ClaimDetail
      try {
        res = await submitClaim(draft.claimId, submitKey.key)
        submitKey.settle()
      } catch (err) {
        submitKey.settle(err)
        throw err
      }
      setSubmitted(res)
      queryClient.invalidateQueries({ queryKey: cardKeys.all })
      queryClient.invalidateQueries({ queryKey: homeKeys.summary })
      queryClient.invalidateQueries({ queryKey: claimKeys.all })
    } catch (err) {
      showServerError(err)
    } finally {
      setBusy(null)
    }
  }

  const resetAll = () => {
    if (isEdit) {
      navigate('/my/claims/new')
      return
    }
    setSubmitted(null)
    setSelected([])
    setClaimId(null)
    setSavedAt(null)
    setActionError(null)
    createKey.renew()
    submitKey.renew()
    form.resetFields()
  }

  // ── 상신 완료 ────────────────────────────────────
  if (submitted) {
    return (
      <>
        <PageHeader title={isEdit ? `결의 ${editClaimId} 수정` : '지출결의 작성'} />
        <Card className="surface-card">
          <Result
            status="success"
            title="결의가 상신되었습니다."
            subTitle={
              <>
                결재자 {submitted.approver?.name ?? '-'} · 결의 번호 {submitted.claimId} ·{' '}
                <Money value={submitted.totalAmount} />
              </>
            }
            extra={[
              <Button key="list" type="primary" onClick={() => navigate('/my/claims')}>
                내 결의 현황 보기
              </Button>,
              <Button key="new" onClick={resetAll}>
                새 결의 작성
              </Button>,
            ]}
          />
        </Card>
      </>
    )
  }

  // ── 수정 모드: 불러오는 중·고칠 수 없는 결의 ─────────
  if (isEdit && (editing.isPending || editing.isError || (editClaim && !['DRAFT', 'REJECTED'].includes(editClaim.claimStatus)))) {
    return (
      <>
        <PageHeader title={`결의 ${editClaimId} 수정`} />
        {editing.isPending ? (
          <Skeleton active paragraph={{ rows: 8 }} />
        ) : editing.isError ? (
          <ErrorAlert error={editing.error} />
        ) : (
          <Card className="surface-card">
            <Result
              status="info"
              title="수정할 수 없는 결의입니다"
              subTitle={
                <>
                  <StatusTag codes={CLAIM_STATUS} value={editClaim?.claimStatus} /> 결재 중이거나 승인된 결의는 수정할 수 없습니다.
                </>
              }
              extra={<Button onClick={() => navigate('/my/claims')}>내 결의 현황</Button>}
            />
          </Card>
        )}
      </>
    )
  }

  // ── 카드 내역 표 ─────────────────────────────────
  const rows = (transactions.data?.items ?? []).filter(
    (t) => t.transactionType === 'APPROVAL' && (t.claimId === null || t.claimId === editClaimId),
  )
  const columns: TableProps<CardTransaction>['columns'] = [
    {
      title: '사용 일시',
      dataIndex: 'transactedAt',
      width: 150,
      render: (v: string) => <span className="num">{formatDateTime(v)}</span>,
    },
    {
      title: '가맹점',
      dataIndex: 'merchantName',
      render: (v: string, row) => (
        <Flex align="center" gap={8} wrap>
          <span style={{ color: row.canceled ? colors.muted : undefined, textDecoration: row.canceled ? 'line-through' : undefined }}>
            {v}
          </span>
          {row.canceled && (
            <Tooltip title="취소된 내역은 결의에 담을 수 없습니다.">
              <Tag color="volcano" style={{ marginInlineEnd: 0 }}>
                취소됨
              </Tag>
            </Tooltip>
          )}
        </Flex>
      ),
    },
    {
      title: '카드',
      dataIndex: 'cardNoLast4',
      width: 90,
      render: (v: string) => <span className="num">•••• {v}</span>,
    },
    {
      title: '금액',
      dataIndex: 'totalAmount',
      align: 'right',
      width: 130,
      render: (v: number, row) => <Money value={v} style={{ color: row.canceled ? colors.muted : undefined }} />,
    },
  ]

  const approverInfo = approver.data?.approver
  const noApprover = approver.isSuccess && !approverInfo
  const canSubmit = selected.length > 0 && rateSum === 100 && !noApprover

  return (
    <>
      <PageHeader
        title={isEdit ? `결의 ${editClaimId} 수정` : '지출결의 작성'}
        description={
          isEdit
            ? '수정 후 같은 결의 번호로 다시 상신합니다.'
            : '카드 내역을 선택하고 용도를 입력해 상신합니다.'
        }
        extra={
          claimId ? (
            <Tag color="default" style={{ padding: '4px 10px' }}>
              결의 {claimId} · 임시 저장 {savedAt ? dayjs(savedAt).format('HH:mm') : ''}
            </Tag>
          ) : undefined
        }
      />

      {isEdit && editClaim?.claimStatus === 'REJECTED' && editClaim.lastRejectReason && (
        <Alert
          type="error"
          showIcon
          style={{ marginBottom: 16 }}
          title="반려된 결의입니다. 사유를 확인하고 수정해 주세요."
          description={editClaim.lastRejectReason}
        />
      )}

      <Form<FormValues>
        form={form}
        layout="vertical"
        initialValues={{ items: [], allocations: [] }}
        requiredMark={false}
        // 상신 검사·서버 오류로 붙인 문구는 그 칸을 고치면 지운다
        onFieldsChange={(changed) => {
          const fixed = changed.filter((f) => f.errors && f.errors.length > 0)
          if (fixed.length > 0) form.setFields(fixed.map((f) => ({ name: f.name, errors: [] })) as FieldsArg)
        }}
      >
        <Row gutter={[20, 20]}>
          <Col xs={24} xl={16}>
            {/* 1. 카드 내역 선택 */}
            <Card
              className="surface-card"
              title={<StepTitle no={1} title="카드 내역 고르기" />}
              extra={
                <DatePicker
                  picker="month"
                  value={effectiveMonth}
                  onChange={changeMonth}
                  allowClear={false}
                  disabledDate={(d) => d.isAfter(dayjs(), 'month')}
                  format="YYYY년 M월"
                />
              }
              styles={{ body: { padding: 0 } }}
            >
              <Typography.Text type="secondary" style={{ display: 'block', padding: '12px 20px 0', fontSize: 13 }}>
                <InfoCircleOutlined /> {formatMonth(effectiveMonth.format('YYYY-MM'))} 미결의 승인 내역 (한 결의에는 같은 월 내역만 담을 수 있습니다)
              </Typography.Text>
              {transactions.isError ? (
                <div style={{ padding: 20 }}>
                  <ErrorAlert error={transactions.error} />
                </div>
              ) : (
                <Table<CardTransaction>
                  rowKey="cardTransactionId"
                  size="middle"
                  loading={transactions.isPending}
                  dataSource={rows}
                  columns={columns}
                  pagination={false}
                  scroll={{ y: 360 }}
                  style={{ marginTop: 8 }}
                  locale={{ emptyText: <Empty description="결의할 카드 내역이 없습니다" /> }}
                  rowSelection={{
                    selectedRowKeys: selected.map((t) => t.cardTransactionId),
                    onChange: (_keys, rowsSelected) => setSelected(rowsSelected),
                    getCheckboxProps: (row) => ({ disabled: row.canceled }),
                  }}
                  onRow={(row) => ({
                    onClick: () => {
                      if (row.canceled) return
                      setSelected((prev) =>
                        prev.some((t) => t.cardTransactionId === row.cardTransactionId)
                          ? prev.filter((t) => t.cardTransactionId !== row.cardTransactionId)
                          : [...prev, row],
                      )
                    },
                    style: { cursor: row.canceled ? 'not-allowed' : 'pointer' },
                  })}
                />
              )}
            </Card>

            {/* 2. 용도·계정과목 */}
            <Card
              className="surface-card"
              title={<StepTitle no={2} title="용도 적기" />}
              style={{ marginTop: 20 }}
              extra={
                selected.length > 1 ? (
                  <Tooltip title="첫 내역의 계정과목·용도를 빈 내역에 채웁니다">
                    <Button size="small" onClick={copyFirstToRest} disabled={!items[0]?.purpose && !items[0]?.accountCode}>
                      첫 내역 내용을 모두에 적용
                    </Button>
                  </Tooltip>
                ) : undefined
              }
            >
              {selected.length === 0 ? (
                <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="카드 내역을 선택해 주세요" />
              ) : (
                <Form.List name="items">
                  {(fields) => (
                    <Flex vertical gap={12}>
                      {fields.map((field, index) => {
                        const tx = selected[index]
                        if (!tx) return null
                        return (
                          <div
                            key={field.key}
                            style={{ border: `1px solid ${colors.border}`, borderRadius: 10, padding: '14px 16px 2px' }}
                          >
                            <Flex justify="space-between" align="flex-start" style={{ marginBottom: 10 }}>
                              <div>
                                <Typography.Text strong>{tx.merchantName}</Typography.Text>
                                <Typography.Text type="secondary" style={{ marginLeft: 8, fontSize: 12 }}>
                                  {formatDateTime(tx.transactedAt)} · •••• {tx.cardNoLast4}
                                </Typography.Text>
                              </div>
                              <div style={{ textAlign: 'right' }}>
                                <Money value={tx.totalAmount} strong />
                                <div className="num" style={{ fontSize: 12, color: colors.muted }}>
                                  공급가 {tx.supplyAmount.toLocaleString('ko-KR')} · 부가세 {tx.vatAmount.toLocaleString('ko-KR')}
                                </div>
                              </div>
                            </Flex>
                            <Flex gap={6} wrap style={{ marginBottom: 10 }}>
                              {PURPOSE_PRESETS.map((p) => (
                                <Tag.CheckableTag
                                  key={p.label}
                                  checked={items[index]?.purpose === p.purpose && items[index]?.accountCode === p.accountCode}
                                  onChange={() => applyPreset(index, p)}
                                  style={{ border: `1px solid ${colors.border}`, marginInlineEnd: 0 }}
                                >
                                  {p.label}
                                </Tag.CheckableTag>
                              ))}
                            </Flex>
                            <Row gutter={12}>
                              <Col xs={24} md={9}>
                                <Form.Item name={[field.name, 'accountCode']} label="계정과목">
                                  <Select
                                    placeholder="선택"
                                    options={accountOptions}
                                    loading={accountCodes.isPending}
                                    showSearch={{ optionFilterProp: 'label' }}
                                  />
                                </Form.Item>
                              </Col>
                              <Col xs={24} md={15}>
                                <Form.Item name={[field.name, 'purpose']} label="용도">
                                  <Input placeholder="예: 팀 점심 회의" maxLength={200} showCount />
                                </Form.Item>
                              </Col>
                            </Row>
                          </div>
                        )
                      })}
                    </Flex>
                  )}
                </Form.List>
              )}
            </Card>

            {/* 3. 부서 배부 */}
            <Card
              className="surface-card"
              title={<StepTitle no={3} title="부서 배부" optional />}
              style={{ marginTop: 20 }}
            >
              {selected.length === 0 ? (
                <Typography.Text type="secondary">카드 내역을 선택하면 카드 소속 부서 100%로 지정됩니다.</Typography.Text>
              ) : (
                <Form.List name="allocations">
                  {(fields, { add, remove }) => (
                    <>
                      <Typography.Paragraph type="secondary" style={{ fontSize: 13 }}>
                        여러 부서 공동 비용은 비율을 나눠 주세요. 끝전은 마감 시 확정됩니다.
                      </Typography.Paragraph>
                      {fields.map((field) => (
                        <Row key={field.key} gutter={12} align="top">
                          <Col flex="auto">
                            <Form.Item name={[field.name, 'departmentCode']} style={{ marginBottom: 12 }}>
                              <Select placeholder="부서 선택" options={deptOptions} loading={departments.isPending} />
                            </Form.Item>
                          </Col>
                          <Col flex="140px">
                            <Form.Item name={[field.name, 'rate']} style={{ marginBottom: 12 }}>
                              <InputNumber min={0} max={100} precision={0} suffix="%" style={{ width: '100%' }} />
                            </Form.Item>
                          </Col>
                          <Col flex="40px">
                            <Button
                              type="text"
                              icon={<DeleteOutlined />}
                              disabled={fields.length <= 1}
                              onClick={() => remove(field.name)}
                              aria-label="배부 줄 삭제"
                            />
                          </Col>
                        </Row>
                      ))}
                      <Flex justify="space-between" align="center">
                        <Button icon={<PlusOutlined />} onClick={() => add({ rate: 0 })}>
                          배부 나누기
                        </Button>
                        <Typography.Text
                          className="num"
                          strong
                          style={{ color: rateSum === 100 ? colors.success : colors.danger }}
                        >
                          합계 {rateSum}% {rateSum === 100 ? '' : '· 100% 필요'}
                        </Typography.Text>
                      </Flex>
                    </>
                  )}
                </Form.List>
              )}
            </Card>
          </Col>

          {/* 오른쪽 요약 */}
          <Col xs={24} xl={8}>
            <div style={{ position: 'sticky', top: 92 }}>
              <Card className="surface-card" title="결의 요약">
                <Typography.Text type="secondary" style={{ fontSize: 13 }}>
                  결재선 <span style={{ fontSize: 12 }}>· 조직도 기준 자동 지정</span>
                </Typography.Text>
                <div style={{ margin: '8px 0 16px' }}>
                  {approver.isPending ? (
                    <Skeleton.Input active size="small" />
                  ) : approverInfo ? (
                    <ApprovalLine
                      steps={[
                        { role: '기안', name: session?.user.name ?? '나', position: session?.user.position, state: 'current' },
                        { role: '결재', name: approverInfo.name, position: approverInfo.position, state: 'wait' },
                      ]}
                    />
                  ) : (
                    <Alert
                      type="warning"
                      showIcon
                      title="결재할 부서장이 없습니다"
                      description="관리자에게 부서장 지정을 요청해 주세요. 임시 저장은 가능합니다."
                    />
                  )}
                </div>

                <Divider style={{ margin: '4px 0 16px' }} />
                <Flex justify="space-between" style={{ marginBottom: 8 }}>
                  <Typography.Text type="secondary">대상 월</Typography.Text>
                  <span>{formatMonth(effectiveMonth.format('YYYY-MM'))}</span>
                </Flex>
                <Flex justify="space-between" style={{ marginBottom: 8 }}>
                  <Typography.Text type="secondary">담은 내역</Typography.Text>
                  <span className="num">{selected.length}건</span>
                </Flex>
                <Flex justify="space-between" style={{ marginBottom: 8 }}>
                  <Typography.Text type="secondary">용도 입력</Typography.Text>
                  <span className="num">
                    {items.filter((i) => i?.purpose?.trim() && i?.accountCode).length} / {selected.length}
                  </span>
                </Flex>
                <Flex justify="space-between" align="baseline" style={{ marginTop: 16 }}>
                  <Typography.Text strong>합계</Typography.Text>
                  <Money value={totalAmount} strong style={{ fontSize: 22 }} />
                </Flex>

                {actionError ? <ErrorAlert error={actionError} style={{ marginTop: 16 }} /> : null}
                {actionError instanceof ApiError && actionError.isNoResponse && (
                  <Typography.Paragraph type="secondary" style={{ fontSize: 12, marginTop: 8 }}>
                    다시 시도해도 중복 처리되지 않습니다.
                  </Typography.Paragraph>
                )}

                <Flex vertical gap={8} style={{ marginTop: 20 }}>
                  <Tooltip
                    title={
                      selected.length === 0
                        ? '카드 내역을 선택해 주세요'
                        : rateSum !== 100
                          ? '배부 비율 합계를 100%로 맞춰 주세요'
                          : noApprover
                            ? '결재할 부서장이 없습니다'
                            : undefined
                    }
                  >
                    <Button
                      type="primary"
                      size="large"
                      icon={<SendOutlined />}
                      block
                      disabled={!canSubmit || busy === 'save'}
                      loading={busy === 'submit'}
                      onClick={handleSubmit}
                    >
                      상신
                    </Button>
                  </Tooltip>
                  <Button
                    icon={<SaveOutlined />}
                    block
                    disabled={selected.length === 0 || busy === 'submit'}
                    loading={busy === 'save'}
                    onClick={handleSave}
                  >
                    임시 저장
                  </Button>
                </Flex>
              </Card>
            </div>
          </Col>
        </Row>
      </Form>
    </>
  )
}

function StepTitle({ no, title, optional }: { no: number; title: string; optional?: boolean }) {
  return (
    <Flex align="center" gap={10}>
      <span
        style={{
          width: 24,
          height: 24,
          borderRadius: 12,
          background: colors.primary,
          color: '#fff',
          display: 'grid',
          placeItems: 'center',
          fontSize: 12,
          fontWeight: 700,
        }}
      >
        {no}
      </span>
      <span>{title}</span>
      {optional && (
        <Typography.Text type="secondary" style={{ fontWeight: 400, fontSize: 12 }}>
          필요할 때만
        </Typography.Text>
      )}
    </Flex>
  )
}
