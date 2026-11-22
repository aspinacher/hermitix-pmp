import { useCallback, useEffect, useState } from 'react'
import { Button, Card, DatePicker, Drawer, Form, Input, Modal, Select, Space, Table, Tag, Typography, message } from 'antd'
import { type Dayjs } from 'dayjs'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'

/**
 * 验收单流程（LC-09，路由 acceptance.list，设计册 10）。
 *
 * <p>GET/POST /api/v1/acceptances（新建带 items 数组批量落项）；行点开抽屉：GET /api/v1/acceptances/{id}
 * （详情带 items 与 passRate）→ 逐项结论 PUT /api/v1/acceptances/items/{iid}（result/note/defectRef）；
 * 生成结论 PUT /api/v1/acceptances/{id}——存在 FAIL 项时选 PASSED/CONDITIONAL 前端拦截
 * （后端 1001 双保险）；CONDITIONAL 必填 mustFixNote（后端同口径）。</p>
 */

/** 验收单列表行（acceptance.list 带项合计子查询） */
interface AcceptanceRow {
  id: number
  title: string
  basisRef?: string
  acceptDate?: string
  customerSigner?: string
  conclusion: string
  itemTotal: number
  itemPassed: number
}

/** 验收项（acceptItem.list） */
interface AcceptanceItem {
  id: number
  deliverable: string
  result: string
  note?: string
  defectRef?: string
}

/** 详情 = 验收单行 + items 数组 + passRate（全 PENDING 或无项时为 null） */
interface AcceptanceDetail extends AcceptanceRow {
  items?: AcceptanceItem[]
  passRate?: number | null
}

interface CreateValues {
  title: string
  basisRef?: string
  acceptDate?: Dayjs
  items?: { deliverable?: string; result?: string }[]
}

/** 验收单结论四态（conclusion Tag：PENDING 灰 / PASSED 绿 / CONDITIONAL 橙 / FAILED 红） */
const CONCLUSION_COLOR: Record<string, string | undefined> = {
  PENDING: undefined, PASSED: 'green', CONDITIONAL: 'orange', FAILED: 'red',
}
/** 验收项结论四态（result Tag 同口径） */
const ITEM_RESULT_COLOR: Record<string, string | undefined> = {
  PENDING: undefined, PASS: 'green', CONDITIONAL: 'orange', FAIL: 'red',
}
const ITEM_RESULT_OPTIONS = [
  { value: 'PENDING', label: 'PENDING · 未确认' },
  { value: 'PASS', label: 'PASS · 通过' },
  { value: 'CONDITIONAL', label: 'CONDITIONAL · 有条件' },
  { value: 'FAIL', label: 'FAIL · 未通过' },
]
const CONCLUSION_OPTIONS = [
  { value: 'PENDING', label: 'PENDING · 待验收' },
  { value: 'PASSED', label: 'PASSED · 验收通过' },
  { value: 'CONDITIONAL', label: 'CONDITIONAL · 有条件通过' },
  { value: 'FAILED', label: 'FAILED · 验收未通过' },
]

export default function AcceptanceList({ http, user }: PluginPageProps) {
  const [rows, setRows] = useState<AcceptanceRow[]>([])
  const [loading, setLoading] = useState(false)
  const [creating, setCreating] = useState(false)
  const [detail, setDetail] = useState<AcceptanceDetail | null>(null)
  const [savingItem, setSavingItem] = useState<number | null>(null)
  const [savingConclusion, setSavingConclusion] = useState(false)
  const [signer, setSigner] = useState('')
  const [nextConclusion, setNextConclusion] = useState('PENDING')
  const [mustFixNote, setMustFixNote] = useState('')
  const [createForm] = Form.useForm<CreateValues>()

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<AcceptanceRow[]>('/api/v1/acceptances')) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  async function openDetail(row: AcceptanceRow) {
    try {
      const data = await http.get<AcceptanceDetail>(`/api/v1/acceptances/${row.id}`)
      setDetail(data)
      setSigner(data.customerSigner ?? '')
      setNextConclusion(data.conclusion ?? 'PENDING')
      setMustFixNote('')
    } catch (cause) {
      showError(cause)
    }
  }

  async function createAcceptance(values: CreateValues) {
    const items = (values.items ?? [])
      .map((item) => ({ deliverable: (item.deliverable ?? '').trim(), result: item.result ?? 'PENDING' }))
      .filter((item) => item.deliverable.length > 0)
    if (items.length === 0) {
      message.warning('请至少填写一条验收项')
      return
    }
    try {
      await http.post('/api/v1/acceptances', {
        title: values.title.trim(),
        basisRef: values.basisRef,
        acceptDate: values.acceptDate ? values.acceptDate.format('YYYY-MM-DD') : undefined,
        items,
      })
      message.success(`验收单已创建（含 ${items.length} 项，结论初始 PENDING）`)
      setCreating(false)
      createForm.resetFields()
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  function patchItem(iid: number, patch: Partial<AcceptanceItem>) {
    setDetail((prev) => prev
      ? { ...prev, items: (prev.items ?? []).map((item) => (item.id === iid ? { ...item, ...patch } : item)) }
      : prev)
  }

  async function saveItem(item: AcceptanceItem) {
    if (!detail) return
    setSavingItem(item.id)
    try {
      await http.put(`/api/v1/acceptances/items/${item.id}`, {
        result: item.result,
        note: item.note ?? '',
        defectRef: item.defectRef ?? '',
      })
      message.success('验收项已保存')
      const data = await http.get<AcceptanceDetail>(`/api/v1/acceptances/${detail.id}`)
      setDetail(data)
    } catch (cause) {
      showError(cause)
    } finally {
      setSavingItem(null)
    }
  }

  async function saveConclusion() {
    if (!detail) return
    const failCount = (detail.items ?? []).filter((item) => item.result === 'FAIL').length
    if ((nextConclusion === 'PASSED' || nextConclusion === 'CONDITIONAL') && failCount > 0) {
      message.warning(`存在 ${failCount} 项 FAIL 未通过——有未过项的验收单不能结论 ${nextConclusion}（与后端校验一致），先整改重验或改结论 FAILED`)
      return
    }
    if (nextConclusion === 'CONDITIONAL' && !mustFixNote.trim()) {
      message.warning('有条件通过（CONDITIONAL）必须填写整改期限/条件说明')
      return
    }
    setSavingConclusion(true)
    try {
      const res = await http.put<AcceptanceDetail & { mustFixNote?: string }>(`/api/v1/acceptances/${detail.id}`, {
        conclusion: nextConclusion,
        customerSigner: signer.trim() || undefined,
        mustFixNote: mustFixNote.trim() || undefined,
      })
      setDetail(res)
      setMustFixNote('')
      message.success('验收结论已保存')
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSavingConclusion(false)
    }
  }

  const columns: DataTableColumn<AcceptanceRow>[] = [
    { title: '标题', dataIndex: 'title', minWidth: 200 },
    { title: '依据', dataIndex: 'basisRef', ellipsis: true, render: (value?: string) => value ?? '—' },
    { title: '验收日期', dataIndex: 'acceptDate', sortable: true, width: 120, render: (value?: string) => value ?? '—' },
    { title: '客户签署人', dataIndex: 'customerSigner', width: 120, render: (value?: string) => value ?? '—' },
    {
      title: '结论', dataIndex: 'conclusion', sortable: true, width: 130,
      render: (value: string) => <Tag color={CONCLUSION_COLOR[value]}>{value}</Tag>,
    },
    {
      title: '通过率', key: 'passRate', width: 100, align: 'right',
      render: (_, row) => (row.itemTotal === 0 ? '—' : `${row.itemPassed}/${row.itemTotal}`),
    },
    {
      title: '操作', key: 'ops', width: 80, resizable: false, alwaysShow: true, fixed: 'right',
      render: (_, row) => <Button type="link" size="small" onClick={() => void openDetail(row)}>详情</Button>,
    },
  ]

  const detailItems = detail?.items ?? []
  const passedCount = detailItems.filter((item) => item.result === 'PASS').length
  const failCount = detailItems.filter((item) => item.result === 'FAIL').length

  return (
    <Card
      title={<PageTitle text="验收单" topic="acceptance.list" />}
      extra={<Button type="primary" onClick={() => setCreating(true)}>新建验收单</Button>}
    >
      <DataTable<AcceptanceRow>
        tableKey="lifecycle.acceptances"
        user={user}
        rowKey="id"
        columns={columns}
        dataSource={rows}
        loading={loading}
        onRow={(record) => ({ onClick: () => void openDetail(record), style: { cursor: 'pointer' } })}
        pagination={{ showSizeChanger: true, showTotal: (count) => `共 ${count} 条` }}
      />

      <Modal
        title="新建验收单"
        open={creating}
        onCancel={() => setCreating(false)}
        onOk={() => createForm.submit()}
        width={680}
        destroyOnHidden
      >
        <Form form={createForm} layout="vertical" onFinish={createAcceptance}>
          <Form.Item name="title" label="标题" rules={[{ required: true, message: '请输入验收单标题' }]}>
            <Input placeholder="如：订单中心 V2 上线验收" />
          </Form.Item>
          <Space size={12} style={{ display: 'flex' }}>
            <Form.Item name="basisRef" label="验收依据（basisRef）">
              <Input placeholder="如：合同编号 / 需求规格书章节" style={{ width: 260 }} />
            </Form.Item>
            <Form.Item name="acceptDate" label="验收日期">
              <DatePicker placeholder="验收日期" style={{ width: 150 }} />
            </Form.Item>
          </Space>
          <Form.Item label="验收项（交付物 + 结论）">
            <Form.List name="items">
              {(fields, { add, remove }) => (
                <Space orientation="vertical" style={{ width: '100%' }}>
                  {fields.map((field) => (
                    <Space key={field.key} style={{ display: 'flex' }} align="baseline">
                      <Form.Item name={[field.name, 'deliverable']} noStyle rules={[{ required: true, message: '交付物必填' }]}>
                        <Input placeholder="交付物，如：订单导出功能演示" style={{ width: 320 }} />
                      </Form.Item>
                      <Form.Item name={[field.name, 'result']} noStyle initialValue="PENDING">
                        <Select options={ITEM_RESULT_OPTIONS} style={{ width: 190 }} />
                      </Form.Item>
                      <Button type="text" danger onClick={() => remove(field.name)}>删除</Button>
                    </Space>
                  ))}
                  <Button type="dashed" onClick={() => add({ result: 'PENDING' })} style={{ width: 140 }}>加一项</Button>
                </Space>
              )}
            </Form.List>
          </Form.Item>
        </Form>
      </Modal>

      <Drawer
        title={detail ? `验收单 · ${detail.title}` : '验收单详情'}
        open={detail !== null}
        onClose={() => setDetail(null)}
        width={760}
      >
        {detail && (
          <>
            <Space size={8} wrap>
              <Tag color={CONCLUSION_COLOR[detail.conclusion]}>{detail.conclusion}</Tag>
              <Typography.Text type="secondary">
                依据：{detail.basisRef ?? '—'}　验收日期：{detail.acceptDate ?? '—'}
              </Typography.Text>
            </Space>
            <Typography.Paragraph style={{ marginTop: 8 }}>
              顶部汇总（passRate）：
              {detail.passRate === null || detail.passRate === undefined
                ? <Typography.Text type="secondary">尚无可汇总的结论（全部 PENDING 或无验收项）</Typography.Text>
                : <Typography.Text strong>{Math.round(detail.passRate * 100)}%</Typography.Text>}
              <Typography.Text type="secondary" style={{ marginLeft: 12 }}>
                共 {detailItems.length} 项 · ✅ 通过 {passedCount} · ❌ 未通过 {failCount}
              </Typography.Text>
            </Typography.Paragraph>

            <Table<AcceptanceItem>
              rowKey="id"
              size="small"
              pagination={false}
              dataSource={detailItems}
              locale={{ emptyText: '该验收单暂无验收项' }}
              columns={[
                { title: '交付物', dataIndex: 'deliverable', width: 200 },
                {
                  title: '结论', dataIndex: 'result', width: 190,
                  render: (value: string, item) => (
                    <Select
                      value={value}
                      options={ITEM_RESULT_OPTIONS}
                      style={{ width: 170 }}
                      onChange={(next) => patchItem(item.id, { result: next })}
                    />
                  ),
                },
                {
                  title: '备注', dataIndex: 'note', width: 130,
                  render: (value: string | undefined, item) => (
                    <Input
                      value={value ?? ''}
                      placeholder="备注"
                      onChange={(event) => patchItem(item.id, { note: event.target.value })}
                    />
                  ),
                },
                {
                  title: '转缺陷', dataIndex: 'defectRef', width: 130,
                  render: (value: string | undefined, item) => (
                    <Input
                      value={value ?? ''}
                      placeholder="缺陷编号"
                      onChange={(event) => patchItem(item.id, { defectRef: event.target.value })}
                    />
                  ),
                },
                {
                  title: '操作', key: 'ops', width: 80,
                  render: (_, item) => (
                    <Button type="link" size="small" loading={savingItem === item.id} onClick={() => void saveItem(item)}>
                      保存
                    </Button>
                  ),
                },
              ]}
            />
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              ❌ 未通过项可在「转缺陷」列登记缺陷编号（只落引用，缺陷登记在缺陷域完成）。
            </Typography.Text>

            <Typography.Title level={5} style={{ marginTop: 20 }}>生成结论</Typography.Title>
            <Space orientation="vertical" size={8} style={{ width: '100%' }}>
              <Space size={8} wrap>
                <Input
                  placeholder="客户签署人"
                  style={{ width: 200 }}
                  value={signer}
                  onChange={(event) => setSigner(event.target.value)}
                />
                <Select
                  value={nextConclusion}
                  options={CONCLUSION_OPTIONS}
                  style={{ width: 230 }}
                  onChange={setNextConclusion}
                />
                <Button type="primary" loading={savingConclusion} onClick={() => void saveConclusion()}>保存结论</Button>
              </Space>
              {nextConclusion === 'CONDITIONAL' && (
                <Input.TextArea
                  rows={2}
                  placeholder="整改期限/条件说明（mustFixNote，有条件通过必填）"
                  value={mustFixNote}
                  onChange={(event) => setMustFixNote(event.target.value)}
                />
              )}
            </Space>
          </>
        )}
      </Drawer>
    </Card>
  )
}
