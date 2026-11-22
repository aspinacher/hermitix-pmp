import { useCallback, useEffect, useState } from 'react'
import {
  Button, Card, Col, DatePicker, Drawer, Empty, Form, Input, InputNumber, List, Modal,
  Popconfirm, Row, Select, Space, Statistic, Tag, Typography, message,
} from 'antd'
import { PlusOutlined } from '@ant-design/icons'
import type { Dayjs } from 'dayjs'
import dayjs from 'dayjs'
import { PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/** 复盘登记时点的聚合快照（retro.snapshotAgg，以 JSON 串存在 dataSnapshot 列；null = 无数据）。 */
interface RetroSnapshot {
  defectTotal?: number | null
  eventTotal?: number | null
  riskCloseRate?: number | null
  hoursTotal?: number | null
}

/** 复盘行（retro.list / retro.get，详情与新建响应另带 items / refs）。 */
interface Retro {
  id: number
  title: string
  heldDate?: string
  dataSnapshot?: string | null
  creator?: string
  items?: RetroItem[]
  refs?: RetroRef[]
}

/** 三栏条目（GOOD|IMPROVE|ACTION）：ACTION 带责任人 / 期限，status OPEN|DONE。 */
interface RetroItem {
  id: number
  kind: string
  text: string
  owner?: string
  dueDate?: string
  status: string
}

/** 素材挂接（EVENT|RISK|CHANGE + 数字编号）。 */
interface RetroRef {
  id: number
  refType: string
  refId: number
}

const KIND_META: Record<string, { label: string; color: string }> = {
  GOOD: { label: '做得好', color: 'green' },
  IMPROVE: { label: '待改进', color: 'orange' },
  ACTION: { label: '行动项', color: 'blue' },
}
const REF_LABEL: Record<string, string> = { EVENT: '事件', RISK: '风险', CHANGE: '变更' }
const KINDS = ['GOOD', 'IMPROVE', 'ACTION'] as const

/** 解析快照 JSON（登记时点数据；非 JSON 旧数据按无数据处理）。 */
function parseSnapshot(raw?: string | null): RetroSnapshot | undefined {
  if (!raw) {
    return undefined
  }
  try {
    const parsed: unknown = JSON.parse(raw)
    if (parsed && typeof parsed === 'object') {
      return parsed as RetroSnapshot
    }
  } catch {
    // 快照列历史上存过非 JSON 内容：忽略，按无数据展示
  }
  return undefined
}

/** 风险关闭率 → 展示文本（0~1 小数；null = 零风险无值）。 */
function closeRateText(rate?: number | null): string {
  if (rate == null) {
    return '—'
  }
  return `${Math.round(rate * 1000) / 10}%`
}

/** 行动项逾期（前端计算）：期限早于今天且仍是 OPEN。 */
function isOverdue(item: RetroItem): boolean {
  return item.kind === 'ACTION' && item.status === 'OPEN' && !!item.dueDate && item.dueDate < dayjs().format('YYYY-MM-DD')
}

/**
 * 复盘（retro.board，LC-10）：复盘卡片墙 + 工作区抽屉（快照聚合卡 / 三栏条目 / 素材挂接）。
 *
 * <p>新建时后端自动生成 data_snapshot 聚合快照（缺陷数/事件数/风险关闭率/工时），响应即带，
 * 详情抽屉顶部展示聚合卡。条目三栏各可增删：单条走 POST items（回全量条目），
 * 删除走 PUT 整体覆盖；ACTION 必填 owner——前端先拦，后端 1001 双保险。</p>
 */
export default function RetroBoard({ http }: PluginPageProps) {
  const [rows, setRows] = useState<Retro[]>([])
  const [loading, setLoading] = useState(false)
  const [creating, setCreating] = useState(false)
  const [active, setActive] = useState<Retro | null>(null)
  const [form] = Form.useForm()

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<Retro[]>('/api/v1/retros').catch(() => [] as Retro[])) ?? [])
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  async function createRetro(values: { title: string; heldDate?: Dayjs }) {
    try {
      const created = await http.post<Retro>('/api/v1/retros', {
        title: values.title.trim(),
        heldDate: values.heldDate ? values.heldDate.format('YYYY-MM-DD') : null,
      })
      message.success('复盘已创建')
      setCreating(false)
      form.resetFields()
      await load()
      // 响应里就带 data_snapshot 聚合：直接打开详情，顶部聚合卡即刻可见
      if (created?.id) {
        setActive(created)
      }
    } catch (cause) {
      showError(cause)
    }
  }

  async function openDetail(retro: Retro) {
    setActive(retro)
    try {
      const detail = await http.get<Retro>(`/api/v1/retros/${retro.id}`)
      if (detail) {
        setActive(detail)
      }
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <Card
      title={<PageTitle text="复盘" topic="retro.board" />}
      extra={(
        <Button type="primary" icon={<PlusOutlined />} onClick={() => { form.resetFields(); setCreating(true) }}>
          新建复盘
        </Button>
      )}
    >
      <Row gutter={[12, 12]}>
        {rows.map((retro) => {
          const snap = parseSnapshot(retro.dataSnapshot)
          return (
            <Col key={retro.id} xs={24} md={12} xl={8}>
              <Card
                hoverable
                size="small"
                onClick={() => void openDetail(retro)}
                title={<Typography.Text strong ellipsis>{retro.title}</Typography.Text>}
              >
                <Typography.Text type="secondary">
                  复盘日 {retro.heldDate ?? '—'} · 创建人 {retro.creator || '—'}
                </Typography.Text>
                {snap && (
                  <Space size={16} wrap style={{ marginTop: 8 }}>
                    <span>缺陷 <b>{snap.defectTotal ?? '—'}</b></span>
                    <span>事件 <b>{snap.eventTotal ?? '—'}</b></span>
                    <span>风险关闭率 <b>{closeRateText(snap.riskCloseRate)}</b></span>
                    <span>工时 <b>{snap.hoursTotal ?? '—'}</b> h</span>
                  </Space>
                )}
              </Card>
            </Col>
          )
        })}
      </Row>
      {!loading && rows.length === 0 && <Empty description="还没有复盘——点右上角「新建复盘」起步" />}

      <Modal title="新建复盘" open={creating} onCancel={() => setCreating(false)} onOk={() => form.submit()} destroyOnHidden>
        <Form form={form} layout="vertical" onFinish={createRetro}>
          <Form.Item name="title" label="复盘标题" rules={[{ required: true, message: '请输入复盘标题' }]}>
            <Input placeholder="如 Sprint 48 复盘" />
          </Form.Item>
          <Form.Item name="heldDate" label="复盘日期">
            <DatePicker style={{ width: '100%' }} placeholder="哪天开的复盘会（可选）" />
          </Form.Item>
        </Form>
        <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
          创建时会自动生成登记时点的聚合快照（缺陷数 / 事件数 / 风险关闭率 / 工时）——快照不随后续数据变化刷新。
        </Typography.Paragraph>
      </Modal>

      <Drawer
        title={active ? `复盘：${active.title}` : '复盘详情'}
        open={active !== null}
        onClose={() => setActive(null)}
        width={960}
        destroyOnHidden
      >
        {active && <RetroWorkspace http={http} retro={active} onUpdated={setActive} />}
      </Drawer>
    </Card>
  )
}

// ── 复盘工作区：快照聚合卡 + 三栏条目 + 素材挂接 ─────────────────────

function RetroWorkspace({ http, retro, onUpdated }: {
  http: PluginPageProps['http']
  retro: Retro
  onUpdated: (detail: Retro) => void
}) {
  const snap = parseSnapshot(retro.dataSnapshot)
  const [refForm] = Form.useForm()
  const [refSaving, setRefSaving] = useState(false)

  /** 单条追加：POST items 回当前全量条目（后端已做 kind/text/owner 校验，前端也先拦）。 */
  async function appendItem(input: { kind: string; text: string; owner?: string; dueDate?: string }) {
    try {
      const items = await http.post<RetroItem[]>(`/api/v1/retros/${retro.id}/items`, {
        kind: input.kind,
        text: input.text,
        owner: input.owner || null,
        dueDate: input.dueDate || null,
      })
      onUpdated({ ...retro, items: items ?? [] })
      message.success('已添加')
    } catch (cause) {
      showError(cause)
    }
  }

  /** 删除 = PUT 整体覆盖（条目没有单删路由）：校验不过后端不动已有条目。 */
  async function removeItem(item: RetroItem) {
    const remaining = (retro.items ?? []).filter((one) => one.id !== item.id)
    try {
      const detail = await http.put<Retro>(`/api/v1/retros/${retro.id}`, {
        items: remaining.map((one) => ({
          kind: one.kind, text: one.text, owner: one.owner || null, dueDate: one.dueDate || null, status: one.status,
        })),
      })
      onUpdated(detail)
      message.success('已删除')
    } catch (cause) {
      showError(cause)
    }
  }

  async function addRef(values: { refType: string; refId: number }) {
    setRefSaving(true)
    try {
      const refs = await http.post<RetroRef[]>(`/api/v1/retros/${retro.id}/refs`, {
        refType: values.refType,
        refId: values.refId,
      })
      onUpdated({ ...retro, refs: refs ?? [] })
      message.success('素材已挂接')
      refForm.resetFields()
    } catch (cause) {
      showError(cause)
    } finally {
      setRefSaving(false)
    }
  }

  return (
    <>
      {/* 顶部聚合卡：data_snapshot 登记时点数据（设计册 §三） */}
      {snap && (
        <Card size="small" style={{ marginBottom: 16 }}>
          <Space size={40} wrap>
            <Statistic title="缺陷数" value={snap.defectTotal ?? '—'} />
            <Statistic title="事件数" value={snap.eventTotal ?? '—'} />
            <Statistic title="风险关闭率" value={closeRateText(snap.riskCloseRate)} />
            <Statistic title="工时合计" value={snap.hoursTotal ?? '—'} suffix="h" />
          </Space>
        </Card>
      )}
      <Row gutter={16}>
        {KINDS.map((kind) => {
          const items = (retro.items ?? []).filter((one) => one.kind === kind)
          return (
            <Col key={kind} span={8}>
              <Space size={6}>
                <Tag color={KIND_META[kind].color}>{KIND_META[kind].label}</Tag>
                <Typography.Text type="secondary">{items.length} 条</Typography.Text>
              </Space>
              <List
                size="small"
                style={{ marginTop: 4 }}
                dataSource={items}
                locale={{ emptyText: '暂无条目' }}
                renderItem={(item) => (
                  <List.Item
                    actions={[(
                      <Popconfirm key="del" title="删除该条目？" onConfirm={() => void removeItem(item)}>
                        <Button type="link" danger size="small">删除</Button>
                      </Popconfirm>
                    )]}
                  >
                    <List.Item.Meta
                      title={<span>{item.text}</span>}
                      description={item.kind === 'ACTION' ? (
                        <Space orientation="vertical" size={0}>
                          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                            责任人 {item.owner || '—'} · 期限 {item.dueDate ?? '—'}
                          </Typography.Text>
                          {isOverdue(item) && (
                            <Typography.Text type="danger" style={{ fontSize: 12 }}>
                              已逾期：期限 {item.dueDate} 已过，仍未完成
                            </Typography.Text>
                          )}
                        </Space>
                      ) : undefined}
                    />
                  </List.Item>
                )}
              />
              <ItemAddBar kind={kind} onAdd={appendItem} />
            </Col>
          )
        })}
      </Row>

      <div style={{ marginTop: 24 }}>
        <Typography.Text strong>素材挂接</Typography.Text>
        <div style={{ marginTop: 8 }}>
          {(retro.refs ?? []).length === 0 ? (
            <Typography.Text type="secondary">
              还没挂接素材——把相关的事件 / 风险 / 变更编号挂进来，复盘有据可查。
            </Typography.Text>
          ) : (
            <Space size={4} wrap>
              {(retro.refs ?? []).map((ref) => (
                <Tag key={ref.id}>{REF_LABEL[ref.refType] ?? ref.refType} #{ref.refId}</Tag>
              ))}
            </Space>
          )}
        </div>
        <Form form={refForm} layout="inline" style={{ marginTop: 8 }} onFinish={addRef} initialValues={{ refType: 'EVENT' }}>
          <Form.Item name="refType" rules={[{ required: true, message: '请选择素材类型' }]}>
            <Select style={{ width: 110 }} options={[
              { value: 'EVENT', label: '事件' },
              { value: 'RISK', label: '风险' },
              { value: 'CHANGE', label: '变更' },
            ]} />
          </Form.Item>
          <Form.Item name="refId" rules={[{ required: true, message: '请填写素材编号' }]}>
            <InputNumber min={1} precision={0} placeholder="素材编号" style={{ width: 130 }} />
          </Form.Item>
          <Form.Item>
            <Button type="primary" htmlType="submit" loading={refSaving}>挂接</Button>
          </Form.Item>
        </Form>
      </div>
    </>
  )
}

// ── 条目新增栏：三栏共用，ACTION 多两个必填/可选字段 ─────────────────

function ItemAddBar({ kind, onAdd }: {
  kind: string
  onAdd: (input: { kind: string; text: string; owner?: string; dueDate?: string }) => Promise<void>
}) {
  const [text, setText] = useState('')
  const [owner, setOwner] = useState('')
  const [due, setDue] = useState<Dayjs | undefined>(undefined)
  const [saving, setSaving] = useState(false)

  async function submit() {
    const content = text.trim()
    if (!content) {
      message.warning('请填写条目内容')
      return
    }
    // 前端拦截：行动项必须填责任人（与后端 1001 双保险）
    if (kind === 'ACTION' && !owner.trim()) {
      message.warning('行动项必须填写责任人')
      return
    }
    setSaving(true)
    try {
      await onAdd({
        kind,
        text: content,
        owner: kind === 'ACTION' ? owner.trim() : undefined,
        dueDate: kind === 'ACTION' && due ? due.format('YYYY-MM-DD') : undefined,
      })
      setText('')
      setOwner('')
      setDue(undefined)
    } finally {
      setSaving(false)
    }
  }

  return (
    <Space orientation="vertical" size={4} style={{ width: '100%', marginTop: 8 }}>
      <Input.TextArea rows={2} value={text} onChange={(event) => setText(event.target.value)}
        placeholder={kind === 'ACTION' ? '写一条行动项…' : '写一条…'} />
      {kind === 'ACTION' && (
        <Space size={4} style={{ width: '100%' }}>
          <Input value={owner} onChange={(event) => setOwner(event.target.value)}
            placeholder="责任人（必填）" style={{ width: '55%' }} />
          <DatePicker value={due} onChange={(value) => setDue(value ?? undefined)}
            placeholder="期限" style={{ width: '45%' }} />
        </Space>
      )}
      <Button size="small" type="primary" block loading={saving} onClick={() => void submit()}>
        添加
      </Button>
    </Space>
  )
}
