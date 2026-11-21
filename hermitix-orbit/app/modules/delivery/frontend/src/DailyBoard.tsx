import { useCallback, useEffect, useState } from 'react'
import { Button, Card, Form, Input, Modal, Popconfirm, Segmented, Space, Tag, Typography, message } from 'antd'
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons'
import dayjs from 'dayjs'
import { DataTable, MarkdownEditor, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 项目管理 → **工作汇报**（`/api/v1/worklogs`，项目级）：日报 / 周报 / 月报 / 季报 / 年报。
 *
 * <p>按周期记录四段结构化文本：**已完成 / 计划 / 风险与问题 / 其它**——比一整块自由文本更好扫读，
 * 也便于以后按周期汇总。周期标识：日报 `2026-10-13`、周报 `2026-W42`（ISO 周）、月报 `2026-10`、
 * 季报 `2026-Q4`、年报 `2026`。
 * 数据走 `/api/v1/worklogs`（宿主自动前缀到当前项目 × 工作类型）。</p>
 */
interface Worklog {
  id: number
  kind: string
  period: string
  title: string
  done?: string
  plan?: string
  risk?: string
  content?: string
  author?: string
  createTime?: string
  updateTime?: string
}

/** 内置汇报类型（值与显示名）；候选项可由基础配置 `daily.kinds` 覆盖 / 增删。 */
const DEFAULT_KINDS = 'DAILY:日报,WEEKLY:周报,MONTHLY:月报,QUARTERLY:季报,YEARLY:年报'
/** 类型标签的配色（按选项顺序循环）。 */
const KIND_COLORS = ['blue', 'geekblue', 'purple', 'cyan', 'magenta', 'gold', 'green', 'volcano']
interface KindOption { value: string; label: string }

/** 解析配置 `值:名,值:名` → 选项（缺「名」用值本身；空用内置）。 */
function parseKinds(raw?: string): KindOption[] {
  const items = ((raw ?? '').trim() || DEFAULT_KINDS).split(',').map((item) => item.trim()).filter(Boolean)
  return items
    .map((item) => {
      const [value, label] = item.split(':').map((part) => part.trim())
      return { value: (value ?? '').toUpperCase(), label: label || value || '' }
    })
    .filter((option) => option.value)
}

/** ISO 周标识（如 `2026-W42`）。 */
function isoWeek(date: dayjs.Dayjs): string {
  const d = new Date(date.year(), date.month(), date.date())
  d.setDate(d.getDate() - ((d.getDay() + 6) % 7) + 3)
  const firstThursday = new Date(d.getFullYear(), 0, 4)
  firstThursday.setDate(firstThursday.getDate() - ((firstThursday.getDay() + 6) % 7) + 3)
  const week = 1 + Math.round((d.getTime() - firstThursday.getTime()) / (7 * 86400000))
  return `${d.getFullYear()}-W${String(week).padStart(2, '0')}`
}

/** 按类型给出「本期」周期建议。 */
function suggestPeriod(kind: string): string {
  const today = dayjs()
  if (kind === 'WEEKLY') {
    return isoWeek(today)
  }
  if (kind === 'MONTHLY') {
    return today.format('YYYY-MM')
  }
  if (kind === 'QUARTERLY') {
    return `${today.year()}-Q${Math.floor(today.month() / 3) + 1}`
  }
  if (kind === 'YEARLY') {
    return String(today.year())
  }
  return today.format('YYYY-MM-DD')
}

export default function DailyBoard({ http, hasPermission, user }: PluginPageProps) {
  const canCreate = hasPermission('daily:create')
  const canEdit = hasPermission('daily:edit')
  const canDelete = hasPermission('daily:delete')
  const [rows, setRows] = useState<Worklog[]>([])
  const [kind, setKind] = useState('DAILY')
  const [loading, setLoading] = useState(false)
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<Worklog | null>(null)
  const [viewing, setViewing] = useState<Worklog | null>(null)
  const [saving, setSaving] = useState(false)
  const [form] = Form.useForm()
  /** 汇报类型候选项：基础配置 `daily.kinds`（可自定义 / 增删），取不到用内置 5 种。 */
  const [kindOptions, setKindOptions] = useState<KindOption[]>(parseKinds())

  useEffect(() => {
    http.get<Record<string, string>>('/api/v1/system/config')
      .then((config) => setKindOptions(parseKinds(config['daily.kinds'])))
      .catch(() => undefined)
  }, [http])

  const kindLabel = (value: string) => kindOptions.find((option) => option.value === value)?.label ?? value
  const kindColor = (value: string) => KIND_COLORS[Math.max(0, kindOptions.findIndex((option) => option.value === value)) % KIND_COLORS.length]

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<Worklog[]>('/api/v1/worklogs', { kind })) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http, kind])
  useEffect(() => { void load() }, [load])

  function openEditor(row?: Worklog) {
    setEditing(row ?? null)
    form.setFieldsValue(row ?? { kind, period: suggestPeriod(kind), title: '' })
    setOpen(true)
  }

  async function submit() {
    const values = await form.validateFields()
    setSaving(true)
    try {
      if (editing) {
        await http.put(`/api/v1/worklogs/${editing.id}`, values)
      } else {
        await http.post('/api/v1/worklogs', values)
      }
      message.success('已保存')
      setOpen(false)
      // 保存后切到该记录的类型，保证仍在视野内
      if (values.kind && values.kind !== kind) {
        setKind(values.kind as string)
      } else {
        await load()
      }
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  async function remove(row: Worklog) {
    try {
      await http.del(`/api/v1/worklogs/${row.id}`)
      message.success('已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  const paragraph = (text?: string) => (
    <Typography.Paragraph style={{ marginBottom: 0, whiteSpace: 'pre-wrap' }}>{text || '—'}</Typography.Paragraph>
  )

  const columns: DataTableColumn<Worklog>[] = [
    {
      title: '汇报', dataIndex: 'title', ellipsis: true,
      render: (value: string, row) => (
        <Space size={8}>
          <Tag color={kindColor(row.kind)}>{kindLabel(row.kind)}</Tag>
          <Typography.Link onClick={() => setViewing(row)}>{value}</Typography.Link>
        </Space>
      ),
    },
    { title: '周期', dataIndex: 'period', width: 130, sortable: true },
    { title: '作者', dataIndex: 'author', width: 120, render: (value?: string) => value || '—' },
    { title: '更新时间', dataIndex: 'updateTime', width: 180, sortable: true, render: (value?: string) => value || '—' },
    {
      title: '操作', key: 'actions', width: 130, resizable: false, alwaysShow: true,
      render: (_: unknown, row) => (
        <Space size={2}>
          <Button type="link" size="small" onClick={() => setViewing(row)}>查看</Button>
          {canEdit && <Button type="link" size="small" onClick={() => openEditor(row)}>编辑</Button>}
          {canDelete && (
            <Popconfirm title={`删除「${row.title}」？`} onConfirm={() => void remove(row)}>
              <Button type="link" size="small" danger>删除</Button>
            </Popconfirm>
          )}
        </Space>
      ),
    },
  ]

  return (
    <Card
      size="small"
      title={<PageTitle text="工作汇报" topic="daily.list" />}
      extra={(
        <Space>
          <Segmented value={kind} onChange={(value) => setKind(value as string)} options={kindOptions} />
          {canCreate && <Button type="primary" icon={<PlusOutlined />} onClick={() => openEditor()}>新建汇报</Button>}
          <Button icon={<ReloadOutlined />} onClick={() => void load()} loading={loading}>刷新</Button>
        </Space>
      )}
    >
      <DataTable<Worklog>
        tableKey="daily.list" user={user} rowKey="id" size="small" columns={columns}
        dataSource={rows} loading={loading} pagination={false}
        search={{ placeholder: '搜索标题 / 内容', localFields: ['title', 'done', 'plan', 'risk', 'content'] }}
      />

      <Modal
        title={editing ? `编辑${kindLabel(editing.kind)}` : '新建汇报'}
        open={open} onCancel={() => setOpen(false)} onOk={() => void submit()}
        confirmLoading={saving} width={720} destroyOnHidden
      >
        <Form form={form} layout="vertical">
          <Space size={12} style={{ display: 'flex' }}>
            <Form.Item name="kind" label="类型" style={{ width: 140 }}>
              <Segmented options={kindOptions}
                onChange={(value) => form.setFieldsValue({ period: suggestPeriod(value as string) })} />
            </Form.Item>
            <Form.Item name="period" label="周期" rules={[{ required: true, message: '请给出周期' }]} style={{ width: 200 }}>
              <Input placeholder="2026-10-13 / 2026-W42 / 2026-10 / 2026-Q4 / 2026" />
            </Form.Item>
            <Form.Item name="title" label="标题" rules={[{ required: true, message: '请输入标题' }]} style={{ flex: 1 }}>
              <Input placeholder="如 10-13 工作日报" />
            </Form.Item>
          </Space>
          <Form.Item name="done" label="已完成" getValueFromEvent={(value: string) => value}><MarkdownEditor compact /></Form.Item>
          <Form.Item name="plan" label="计划" getValueFromEvent={(value: string) => value}><MarkdownEditor compact /></Form.Item>
          <Form.Item name="risk" label="风险 / 问题" getValueFromEvent={(value: string) => value}><MarkdownEditor compact /></Form.Item>
          <Form.Item name="content" label="其它" getValueFromEvent={(value: string) => value}><MarkdownEditor compact /></Form.Item>
        </Form>
      </Modal>

      <Modal
        title={viewing ? `${kindLabel(viewing.kind)} · ${viewing.period}` : '查看汇报'}
        open={Boolean(viewing)} onCancel={() => setViewing(null)} footer={null} width={680} destroyOnHidden
      >
        {viewing && (
          <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
            <Typography.Title level={5} style={{ margin: 0 }}>{viewing.title}</Typography.Title>
            <Space size={8}>
              <Tag color={kindColor(viewing.kind)}>{kindLabel(viewing.kind)}</Tag>
              <Typography.Text type="secondary">{viewing.period} · {viewing.author ?? '—'}</Typography.Text>
            </Space>
            <div><Typography.Text strong>已完成</Typography.Text>{paragraph(viewing.done)}</div>
            <div><Typography.Text strong>计划</Typography.Text>{paragraph(viewing.plan)}</div>
            <div><Typography.Text strong>风险 / 问题</Typography.Text>{paragraph(viewing.risk)}</div>
            <div><Typography.Text strong>其它</Typography.Text>{paragraph(viewing.content)}</div>
          </Space>
        )}
      </Modal>
    </Card>
  )
}
