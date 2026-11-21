import { useCallback, useEffect, useMemo, useState } from 'react'
import {
  Button, Card, Checkbox, Divider, Empty, Form, Input, Modal, Popconfirm, Progress, Select, Space, Tag, Tooltip, Typography, message,
} from 'antd'
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons'
import { showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 项目管理 › **项目阶段**（`/pm` 页签之一，路由 key `pm.phases`）：PMP 五大过程组的载体（T-8 的 P0/P1 前端）。
 *
 * <p>两块内容：</p>
 * <ul>
 *   <li><b>阶段条</b>——一个项目被切成若干阶段（启动 / 规划 / 执行 / 收尾），横向排开，可改名 / 增删 /
 *       改状态 / 填计划起止与负责人。**首次打开由后端幂等种入默认模板**（`GET /phases` 顺带种子），
 *       故空项目点进来就能看到一条能读懂的阶段条，而不是「先建四个阶段」。</li>
 *   <li><b>过程清单</b>——<b>降低人员能力要求</b>的核心：按阶段分组的一串「这个阶段大概要做什么」。
 *       完成态以后端**自动判定**为主（项声明了统计口径的，有数据即算已完成），无数据痕迹的过程
 *       （如「评审会开过了」）才允许人工勾选。自动项禁止手点，避免「勾了但没数据」的假完成。</li>
 * </ul>
 *
 * <p>PMP 的「监控」过程组贯穿全生命周期，因此**不单列成段**——它是横跨阶段条的一个视角（后续 P3 的
 * 偏差 / 变更 / 风险归它管），此处只在阶段条旁注一句。</p>
 *
 * <p>接口（经宿主注入的 `http` 自动前缀到当前工作空间）：`GET|POST /api/v1/phases`、
 * `GET|PUT|DELETE /api/v1/phases/{id}`、`POST /api/v1/phases/{id}/advance|rollback`、
 * `GET /api/v1/phase-checklist`、`PUT /api/v1/phase-checklist/{id}`。
 * 读需 `board:view`，写需 `project:configure`。</p>
 */
interface Phase {
  id: number
  name: string
  orderIndex: number
  status: string
  plannedStart?: string | null
  plannedEnd?: string | null
  actualStart?: string | null
  actualEnd?: string | null
  owner?: string | null
  note?: string | null
}

interface ChecklistItem {
  id: number
  phase: string
  title: string
  hint?: string | null
  orderIndex: number
  /** 统计口径 key；非空 = **由数据自动判定**，不可手点 */
  statsKey?: string | null
  doneManual?: number | boolean
  done: boolean
  /** 统计口径失效时后端带出（该项按「未完成」处理） */
  statError?: string
}

/** 阶段状态：码 → 中文 / 颜色（码不变，后端按码校验） */
const STATUS: Record<string, { label: string; color: string }> = {
  PENDING: { label: '未开始', color: 'default' },
  ACTIVE: { label: '进行中', color: 'processing' },
  DONE: { label: '已完成', color: 'success' },
  SKIPPED: { label: '已跳过', color: 'warning' },
}
const STATUS_OPTIONS = Object.entries(STATUS).map(([value, item]) => ({ value, label: item.label }))

/** 是否由数据自动判定（声明了统计口径即不可手点） */
const isAuto = (item: ChecklistItem) => Boolean(item.statsKey && item.statsKey.length > 0)

export default function PhaseView({ http, hasPermission }: PluginPageProps) {
  const canManage = hasPermission('project:configure')
  const [phases, setPhases] = useState<Phase[]>([])
  const [items, setItems] = useState<ChecklistItem[]>([])
  const [loading, setLoading] = useState(false)
  const [busy, setBusy] = useState(false)
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<Phase | null>(null)
  const [form] = Form.useForm()

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const [phaseRows, checklistRows] = await Promise.all([
        http.get<Phase[]>('/api/v1/phases').catch(() => [] as Phase[]),
        http.get<ChecklistItem[]>('/api/v1/phase-checklist').catch(() => [] as ChecklistItem[]),
      ])
      setPhases(phaseRows ?? [])
      setItems(checklistRows ?? [])
    } finally {
      setLoading(false)
    }
  }, [http])
  useEffect(() => { void load() }, [load])

  /** 过程清单按阶段名分组（阶段名由 pm_phase.name 决定，不建外键——阶段可自由增删改名）。 */
  const grouped = useMemo(() => {
    const map = new Map<string, ChecklistItem[]>()
    for (const item of items) {
      const list = map.get(item.phase) ?? []
      list.push(item)
      map.set(item.phase, list)
    }
    return map
  }, [items])

  /** 清单展示用的分组顺序：先按阶段条顺序，再补上「有条目但阶段已删」的孤儿分组。 */
  const groups = useMemo(() => {
    const names = phases.map((phase) => phase.name)
    for (const name of grouped.keys()) {
      if (!names.includes(name)) {
        names.push(name)
      }
    }
    return names.filter((name) => grouped.has(name))
  }, [phases, grouped])

  const doneCount = items.filter((item) => item.done).length

  function openEditor(row?: Phase) {
    setEditing(row ?? null)
    form.setFieldsValue(row ?? { name: '', status: 'PENDING' })
    setOpen(true)
  }

  async function submit() {
    const values = await form.validateFields()
    setBusy(true)
    try {
      if (editing) {
        // orderIndex 必填（拖动重排用）；编辑时保持原值，避免被当成 0
        await http.put(`/api/v1/phases/${editing.id}`, { ...values, orderIndex: editing.orderIndex })
      } else {
        await http.post('/api/v1/phases', values)
      }
      message.success('已保存')
      setOpen(false)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  async function remove(row: Phase) {
    try {
      await http.del(`/api/v1/phases/${row.id}`)
      message.success('已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 推进 / 回退：纯状态迁移（门禁按设计在「计划 › 流程视图」，不在这里）。 */
  async function advance(row: Phase, rollback: boolean) {
    try {
      await http.post(`/api/v1/phases/${row.id}/${rollback ? 'rollback' : 'advance'}`, {})
      message.success(rollback ? '已回退' : '已推进')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function toggle(item: ChecklistItem, done: boolean) {
    try {
      await http.put(`/api/v1/phase-checklist/${item.id}`, { done })
      setItems((prev) => prev.map((row) => (row.id === item.id ? { ...row, done } : row)))
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <Card
      size="small"
      loading={loading}
      title="项目阶段"
      extra={(
        <Space>
          {canManage && (
            <Button type="primary" icon={<PlusOutlined />} onClick={() => openEditor()}>新建阶段</Button>
          )}
          <Button icon={<ReloadOutlined />} onClick={() => void load()} loading={loading}>刷新</Button>
        </Space>
      )}
    >
      {/* 阶段条：横向排开；监控过程组横跨，故不单列 */}
      <Space orientation="vertical" size={10} style={{ display: 'flex' }}>
        <Space size={8} wrap align="center">
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            按 PMP 过程组划分的项目阶段（默认模板：启动 / 规划 / 执行 / 收尾）。
          </Typography.Text>
          <Tooltip title="PMP 的「监控」过程组贯穿全生命周期，故不单列成段——它是横跨各阶段的一个视角。">
            <Typography.Text type="secondary" style={{ fontSize: 12, textDecoration: 'underline dotted', cursor: 'help' }}>
              监控横跨全程
            </Typography.Text>
          </Tooltip>
        </Space>

        {phases.length === 0 ? (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="还没有阶段" />
        ) : (
          <Space size={12} wrap align="start">
            {phases.map((phase) => (
              <Card
                key={phase.id}
                size="small"
                style={{ width: 260 }}
                title={(
                  <Space size={6} wrap>
                    <Tag color={STATUS[phase.status]?.color ?? 'default'}>
                      {STATUS[phase.status]?.label ?? phase.status}
                    </Tag>
                    <Typography.Text strong>{phase.name}</Typography.Text>
                  </Space>
                )}
                extra={canManage && (
                  <Space size={2}>
                    {phase.status === 'DONE' ? (
                      <Button type="link" size="small" onClick={() => void advance(phase, true)}>回退</Button>
                    ) : (
                      <Tooltip title="把本阶段置为已完成，并让下一阶段进入进行中">
                        <Button type="link" size="small" onClick={() => void advance(phase, false)}>推进</Button>
                      </Tooltip>
                    )}
                    <Button type="link" size="small" onClick={() => openEditor(phase)}>编辑</Button>
                    <Popconfirm title={`删除阶段「${phase.name}」？`} onConfirm={() => void remove(phase)}>
                      <Button type="link" size="small" danger>删除</Button>
                    </Popconfirm>
                  </Space>
                )}
              >
                <Space orientation="vertical" size={2} style={{ display: 'flex', fontSize: 12 }}>
                  <Typography.Text type="secondary">
                    计划：{phase.plannedStart || '—'} ~ {phase.plannedEnd || '—'}
                  </Typography.Text>
                  {phase.owner && <Typography.Text type="secondary">负责人：{phase.owner}</Typography.Text>}
                  {phase.note && <Typography.Text type="secondary">{phase.note}</Typography.Text>}
                </Space>
              </Card>
            ))}
          </Space>
        )}

        {/* 过程清单（引导层）：按阶段分组，完成态自动判定优先 */}
        <Divider style={{ margin: '4px 0' }} />
        <Space size={8} align="center">
          <Typography.Text strong>过程清单</Typography.Text>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            这一阶段大概要做什么——<b>有数据即自动打勾</b>，无数据痕迹的才需人工勾选
          </Typography.Text>
          {items.length > 0 && <Tag color="blue">已完成 {doneCount}/{items.length}</Tag>}
        </Space>
        {items.length > 0 && (
          <Progress percent={Math.round((doneCount / items.length) * 100)} showInfo={false} />
        )}

        {groups.length === 0 ? (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="还没有清单" />
        ) : (
          <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
            {groups.map((name) => (
              <div key={name}>
                <Typography.Text strong style={{ fontSize: 13 }}>{name}</Typography.Text>
                <Space orientation="vertical" size={4} style={{ display: 'flex', marginTop: 6 }}>
                  {(grouped.get(name) ?? []).map((item) => (
                    <Checkbox
                      key={item.id}
                      checked={item.done}
                      disabled={!canManage || isAuto(item)}
                      onChange={(event) => void toggle(item, event.target.checked)}
                    >
                      <Space size={6} wrap>
                        <span>{item.title}</span>
                        {item.hint && (
                          <Typography.Text type="secondary" style={{ fontSize: 12 }}>{item.hint}</Typography.Text>
                        )}
                        {isAuto(item) && <Tag color="geekblue">自动判定</Tag>}
                        {item.statError && <Tag color="red">{item.statError}</Tag>}
                      </Space>
                    </Checkbox>
                  ))}
                </Space>
              </div>
            ))}
          </Space>
        )}
      </Space>

      <Modal
        title={editing ? `编辑阶段：${editing.name}` : '新建阶段'}
        open={open}
        onCancel={() => setOpen(false)}
        onOk={() => void submit()}
        confirmLoading={busy}
        width={560}
        destroyOnHidden
      >
        <Form form={form} layout="vertical">
          <Space size={12} style={{ display: 'flex' }}>
            <Form.Item name="name" label="阶段名" rules={[{ required: true, message: '请输入阶段名' }]} style={{ flex: 1 }}>
              <Input placeholder="如 启动 / 规划 / 执行 / 收尾" />
            </Form.Item>
            <Form.Item name="status" label="状态" style={{ width: 140 }}>
              <Select options={STATUS_OPTIONS} />
            </Form.Item>
          </Space>
          <Space size={12} style={{ display: 'flex' }}>
            <Form.Item name="plannedStart" label="计划开始" style={{ flex: 1 }}>
              <Input placeholder="2026-10-01" />
            </Form.Item>
            <Form.Item name="plannedEnd" label="计划结束" style={{ flex: 1 }}>
              <Input placeholder="2026-10-31" />
            </Form.Item>
          </Space>
          <Form.Item name="owner" label="负责人">
            <Input placeholder="可选" />
          </Form.Item>
          <Form.Item name="note" label="说明">
            <Input.TextArea rows={2} placeholder="可选" />
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  )
}
