import { CheckCircleFilled, CloseCircleFilled, LinkOutlined } from '@ant-design/icons'
import { useQuery } from '@tanstack/react-query'
import { Alert, Button, Card, DatePicker, Descriptions, Drawer, Empty, Flex, Segmented, Skeleton, Table, Tag, Typography } from 'antd'
import type { TableProps } from 'antd'
import dayjs from 'dayjs'
import { useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { getJournalEntries, getJournalEntry, ledgerKeys } from '../../api/ledger'
import type { EntryType, JournalEntrySummary, JournalLine } from '../../api/types'
import { colors } from '../../app/theme'
import { ErrorAlert } from '../../components/ErrorAlert'
import { Money } from '../../components/Money'
import { PageHeader } from '../../components/PageHeader'
import { StatusTag } from '../../components/StatusTag'
import { cardCompanyName, ENTRY_TYPE } from '../../lib/codes'
import { formatDate, formatMonth } from '../../lib/format'

// 전표 조회(기획서 6장, API-LED-001·002)
// 결의를 승인하면 같은 트랜잭션에서 전표가 만들어진다(차변 비용·부가세대급금 / 대변 미지급금).
// 카드 취소가 들어오면 원 전표를 고치지 않고 반대 분개를 새로 만든다. 원 전표는 수정·삭제할 수 없다.

type TypeFilter = 'ALL' | EntryType

export function JournalEntriesPage() {
  const [params, setParams] = useSearchParams()
  const month = params.get('month') ?? dayjs().subtract(1, 'month').format('YYYY-MM')
  const [type, setType] = useState<TypeFilter>('ALL')
  const [page, setPage] = useState(1)
  const openId = params.get('entry') ? Number(params.get('entry')) : null

  const setParam = (key: string, value: string | null) => {
    const p = new URLSearchParams(params)
    if (value) p.set(key, value)
    else p.delete(key)
    setParams(p, { replace: true })
  }

  const query = { month, entryType: type === 'ALL' ? undefined : type, page, size: 20 }
  const list = useQuery({ queryKey: ledgerKeys.list(query), queryFn: () => getJournalEntries(query) })

  const columns: TableProps<JournalEntrySummary>['columns'] = [
    { title: '전표번호', dataIndex: 'entryNo', render: (v: string) => <span className="num">{v}</span> },
    { title: '전표일', dataIndex: 'entryDate', width: 110, render: (v: string) => <span className="num">{formatDate(v)}</span> },
    {
      title: '구분',
      dataIndex: 'entryType',
      width: 100,
      render: (v: EntryType) => <StatusTag codes={ENTRY_TYPE} value={v} />,
    },
    { title: '결의', dataIndex: 'claimId', width: 80, render: (v: number) => <span className="num">{v}</span> },
    { title: '차변 합계', dataIndex: 'debitTotal', align: 'right', render: (v: number) => <Money value={v} /> },
    { title: '대변 합계', dataIndex: 'creditTotal', align: 'right', render: (v: number) => <Money value={v} /> },
    {
      title: '차대',
      dataIndex: 'balanced',
      width: 70,
      align: 'center',
      render: (v: boolean) =>
        v ? <CheckCircleFilled style={{ color: colors.success }} /> : <CloseCircleFilled style={{ color: colors.danger }} />,
    },
    {
      title: '연결',
      key: 'link',
      width: 150,
      render: (_, r) =>
        r.originalEntryId ? (
          <Tag color="purple">원 전표 {r.originalEntryId}</Tag>
        ) : r.reversalEntryIds.length ? (
          <Tag color="purple">반대 분개 {r.reversalEntryIds.length}건</Tag>
        ) : null,
    },
  ]

  return (
    <>
      <PageHeader
        title="전표 조회"
        description="결의를 승인하면 만들어진 전표예요. 원 전표는 고치지 않고, 카드 취소는 반대 분개로 남겨요."
        extra={
          <DatePicker
            picker="month"
            allowClear={false}
            format="YYYY년 M월 귀속"
            value={dayjs(`${month}-01`)}
            disabledDate={(d) => d.isAfter(dayjs(), 'month')}
            onChange={(v) => {
              if (!v) return
              setParam('month', v.format('YYYY-MM'))
              setPage(1)
            }}
          />
        }
      />

      <Card className="surface-card" styles={{ body: { padding: 0 } }}>
        <Flex justify="space-between" align="center" style={{ padding: '14px 20px' }} wrap gap={8}>
          <Segmented<TypeFilter>
            value={type}
            onChange={(v) => {
              setType(v)
              setPage(1)
            }}
            options={[
              { value: 'ALL', label: '전체' },
              { value: 'NORMAL', label: '일반' },
              { value: 'REVERSAL', label: '반대 분개' },
            ]}
          />
          <Typography.Text type="secondary" style={{ fontSize: 13 }}>
            {formatMonth(month)} 귀속 {list.data ? `${list.data.totalCount.toLocaleString('ko-KR')}건` : ''} · 귀속월은 카드 거래일의 달이에요(그 달이 확정됐으면 다음 열린 달)
          </Typography.Text>
        </Flex>
        {list.isError ? (
          <div style={{ padding: 20 }}>
            <ErrorAlert error={list.error} />
          </div>
        ) : (
          <Table<JournalEntrySummary>
            rowKey="journalEntryId"
            scroll={{ x: 960 }}
            loading={list.isPending}
            dataSource={list.data?.items ?? []}
            columns={columns}
            onRow={(r) => ({ onClick: () => setParam('entry', String(r.journalEntryId)), style: { cursor: 'pointer' } })}
            rowClassName={(r) => (r.balanced ? '' : 'row-mismatch')}
            pagination={{
              current: page,
              pageSize: 20,
              total: list.data?.totalCount ?? 0,
              onChange: setPage,
              showSizeChanger: false,
              showTotal: (t) => `${t.toLocaleString('ko-KR')}건`,
            }}
            locale={{ emptyText: <Empty description={`${formatMonth(month)} 귀속 전표가 없어요`} /> }}
          />
        )}
      </Card>

      <EntryDrawer id={openId} onClose={() => setParam('entry', null)} onOpen={(id) => setParam('entry', String(id))} />
    </>
  )
}

function EntryDrawer({ id, onClose, onOpen }: { id: number | null; onClose: () => void; onOpen: (id: number) => void }) {
  const detail = useQuery({ queryKey: ledgerKeys.detail(id ?? 0), queryFn: () => getJournalEntry(id!), enabled: id !== null })
  const e = detail.data

  const lineColumns: TableProps<JournalLine>['columns'] = [
    { title: '#', dataIndex: 'lineNo', width: 40 },
    {
      title: '계정과목',
      key: 'account',
      render: (_, l) => (
        <div>
          {l.accountName} <span className="num" style={{ color: colors.muted, fontSize: 12 }}>({l.accountCode})</span>
          <div style={{ fontSize: 12, color: colors.muted }}>
            {l.departmentCode}
            {l.cardCompanyCode ? ` · ${l.cardCompanyName ?? cardCompanyName(l.cardCompanyCode)}` : ''}
          </div>
        </div>
      ),
    },
    {
      title: '차변',
      key: 'debit',
      align: 'right',
      render: (_, l) => (l.debitCredit === 'D' ? <Money value={l.amount} /> : null),
    },
    {
      title: '대변',
      key: 'credit',
      align: 'right',
      render: (_, l) => (l.debitCredit === 'C' ? <Money value={l.amount} /> : null),
    },
  ]

  return (
    <Drawer open={id !== null} onClose={onClose} size={620} title={e ? <span className="num">{e.entryNo}</span> : '전표'}>
      {detail.isPending ? (
        <Skeleton active />
      ) : detail.isError ? (
        <ErrorAlert error={detail.error} />
      ) : e ? (
        <>
          <Descriptions
            size="small"
            column={2}
            items={[
              { key: 'type', label: '구분', children: <StatusTag codes={ENTRY_TYPE} value={e.entryType} /> },
              { key: 'date', label: '전표일', children: formatDate(e.entryDate) },
              { key: 'month', label: '귀속월', children: formatMonth(e.accountingMonth) },
              { key: 'claim', label: '출처 결의', children: `결의 ${e.claimId}` },
            ]}
          />
          {e.originalEntryId && (
            <Alert
              style={{ marginTop: 16 }}
              type="info"
              showIcon
              icon={<LinkOutlined />}
              title="카드 취소로 만든 반대 분개예요. 원 전표는 그대로 두고 차변·대변을 바꿔 새로 남겼어요."
              action={
                <Button size="small" onClick={() => onOpen(e.originalEntryId!)}>
                  원 전표 보기
                </Button>
              }
            />
          )}
          {e.reversalEntryIds.length > 0 && (
            <Alert
              style={{ marginTop: 16 }}
              type="warning"
              showIcon
              icon={<LinkOutlined />}
              title={`이 전표에는 카드 취소로 만든 반대 분개가 ${e.reversalEntryIds.length}건 있어요.`}
              action={
                <Flex gap={6}>
                  {e.reversalEntryIds.map((rid, i) => (
                    <Button key={rid} size="small" onClick={() => onOpen(rid)}>
                      {e.reversalEntryIds.length === 1 ? '반대 분개 보기' : `반대 분개 ${i + 1}`}
                    </Button>
                  ))}
                </Flex>
              }
            />
          )}
          <Typography.Title level={5} style={{ marginTop: 24 }}>
            분개
          </Typography.Title>
          <Table<JournalLine>
            size="small"
            rowKey="lineNo"
            pagination={false}
            dataSource={e.lines}
            columns={lineColumns}
            summary={() => (
              <Table.Summary.Row>
                <Table.Summary.Cell index={0} colSpan={2}>
                  <Flex align="center" gap={8}>
                    <b>합계</b>
                    {e.balanced ? (
                      <Tag color="success" icon={<CheckCircleFilled />}>
                        차대 일치
                      </Tag>
                    ) : (
                      <Tag color="error" icon={<CloseCircleFilled />}>
                        차대 불일치
                      </Tag>
                    )}
                  </Flex>
                </Table.Summary.Cell>
                <Table.Summary.Cell index={1} align="right">
                  <Money value={e.debitTotal} strong />
                </Table.Summary.Cell>
                <Table.Summary.Cell index={2} align="right">
                  <Money value={e.creditTotal} strong />
                </Table.Summary.Cell>
              </Table.Summary.Row>
            )}
          />
          <Typography.Paragraph type="secondary" style={{ fontSize: 12, marginTop: 12 }}>
            전표·분개는 고칠 수 없는 기록이에요(앱 계정은 조회·추가만). 부가세가 0원인 거래는 부가세 줄을 만들지 않아요.
          </Typography.Paragraph>
        </>
      ) : null}
    </Drawer>
  )
}
