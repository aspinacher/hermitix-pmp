import { useCallback, useEffect, useMemo, useState } from 'react'
import { Button, Card, DatePicker, Empty, Form, Input, InputNumber, Modal, Select, Space, Tag, Tooltip, Typography, message } from 'antd'
import dayjs from 'dayjs'
import { MarkdownEditor, PageTitle, showError, fetchAll } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 测试计划 —— **工作包拆解（WBS）/ 甘特图**：按「计划 vs 实际」排项目的实施计划。
 *
 * <p>每一行是一项工作包（计划）：可维护 **人工（人天）**、**计划开始 / 结束**、**实际开始 / 结束**；
 * 右侧时间轴上并排画**计划条（浅）**与**实际条（实）**，一眼看出是否延期。排期存扩展表
 * `plan_schedule`（计划）与 `plan_actual`（实际 + 人工）。</p>
 */
export interface TestPlan {
  id: number
  name: string
  description?: string
  environment?: string
  caseIds?: number[]
  caseCount?: number
  status?: string
  scheduleType?: string
  cronExpression?: string
  creator?: string
  createTime?: string
  updateTime?: string
  /** 计划起止（yyyy-MM-dd） */
  startDate?: string
  endDate?: string
  /** 实际起止 + 人工（人天） */
  actualStart?: string
  actualEnd?: string
  effort?: number
  /** 所属项目迭代（需求 29-7）：归入后带出迭代名 */
  iterationId?: number
  iterationName?: string
}

const PLAN_STATUS: Record<string, string> = {
  DRAFT: 'default', ACTIVE: 'green', PAUSED: 'orange', ARCHIVED: 'default',
}

export default function PlanList({ http, hasPermission, navigate }: PluginPageProps) {
  const [rows, setRows] = useState<TestPlan[]>([])
  const [loading, setLoading] = useState(false)
  const [keyword, setKeyword] = useState('')
  const [creating, setCreating] = useState(false)
  const [form] = Form.useForm()
  /** 迭代筛选与逐行归属（需求 29-7） */
  const [iterations, setIterations] = useState<{ id: number; name: string }[]>([])
  const [iterationFilter, setIterationFilter] = useState<number | undefined>(undefined)

  const canManage = hasPermission('plan:manage')

  const load = useCallback(async () => {
    setLoading(true)
    try {
      // 甘特图要**全部**工作包：经 fetchAll 逐页取（服务端每页钳到 100，直接发大 pageSize 会静默丢）
      const data = await fetchAll<TestPlan>(http, '/api/v1/plans', {
        keyword: keyword || undefined,
        iterationId: iterationFilter ?? undefined,
      })
      setRows(data)
    } finally {
      setLoading(false)
    }
  }, [http, keyword, iterationFilter])

  useEffect(() => {
    void load()
  }, [load])

  // 迭代列表（项目级，来自内核）：给「迭代」筛选与逐行归属用
  useEffect(() => {
    http.get<{ id: number; name: string }[]>('/api/v1/iterations')
      .then((data) => setIterations(data ?? []))
      .catch(() => setIterations([]))
  }, [http])

  /** 把某个计划归入某迭代（value 为 0 / undefined 即清除） */
  async function assignIteration(planId: number, value?: number) {
    try {
      await http.post('/api/v1/plans/iteration', {
        planIds: [planId],
        iterationId: value && value > 0 ? value : null,
      })
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function create(values: Partial<TestPlan>) {
    try {
      await http.post('/api/v1/plans', values)
      message.success('工作包已创建')
      setCreating(false)
      form.resetFields()
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 保存排期：把当前行 + patch 合并后整体提交（后端按计划/实际两张扩展表落库） */
  async function saveSchedule(row: TestPlan, patch: Record<string, unknown>) {
    try {
      await http.put(`/api/v1/plans/${row.id}/schedule`, {
        plannedStart: row.startDate ?? null,
        plannedEnd: row.endDate ?? null,
        actualStart: row.actualStart ?? null,
        actualEnd: row.actualEnd ?? null,
        effort: row.effort ?? null,
        ...patch,
      })
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 时间轴范围（天）：覆盖全部计划与实际排期 */
  const span = useMemo(() => {
    const dates: string[] = []
    for (const row of rows) {
      for (const value of [row.startDate, row.endDate, row.actualStart, row.actualEnd]) {
        if (value) {
          dates.push(value)
        }
      }
    }
    if (dates.length === 0) {
      return { min: dayjs(), days: 7 }
    }
    const sorted = dates.map((d) => dayjs(d)).sort((a, b) => a.valueOf() - b.valueOf())
    return { min: sorted[0], days: Math.max(1, sorted[sorted.length - 1].diff(sorted[0], 'day') + 1) }
  }, [rows])

  /** 甘特条位置（百分比）：start..end → left / width */
  function barStyle(start?: string, end?: string) {
    if (!start || !end) {
      return null
    }
    const s = dayjs(start)
    const e = dayjs(end)
    const offset = s.diff(span.min, 'day')
    const length = Math.max(1, e.diff(s, 'day') + 1)
    return { left: `${(offset / span.days) * 100}%`, width: `${(length / span.days) * 100}%` }
  }

  const ticks = useMemo(() => {
    const count = Math.min(8, span.days)
    return Array.from({ length: count + 1 }, (_, i) => span.min.add(Math.round((span.days * i) / count), 'day'))
  }, [span])

  const range = (value?: string) => (value ? dayjs(value) : null)

  return (
    <Card
      title={<PageTitle text="测试计划（工作包拆解 / 甘特图）" topic="plan.list" />}
      loading={loading}
      extra={
        <Space>
          <Input.Search
            placeholder="按名称 / 描述搜索"
            allowClear
            style={{ width: 200 }}
            onSearch={(value) => setKeyword(value.trim())}
          />
          <Select
            allowClear
            placeholder="全部迭代"
            style={{ width: 150 }}
            value={iterationFilter}
            options={iterations.map((item) => ({ value: item.id, label: item.name }))}
            onChange={(value) => setIterationFilter(value)}
          />
          {canManage && (
            <Button type="primary" onClick={() => setCreating(true)}>
              新建工作包
            </Button>
          )}
        </Space>
      }
    >
      {/* 表头 + 时间刻度 */}
      <div style={{ display: 'flex', borderBottom: '1px solid #f0f0f0', paddingBottom: 6, alignItems: 'flex-end' }}>
        <div style={{ width: 860, flexShrink: 0, display: 'flex', fontWeight: 600, fontSize: 13 }}>
          <span style={{ width: 300 }}>工作包（WBS）</span>
          <span style={{ width: 90 }}>人工</span>
          <span style={{ width: 165 }}>计划</span>
          <span style={{ width: 165 }}>实际</span>
          <span style={{ width: 140 }}>迭代</span>
        </div>
        <div style={{ flex: 1, position: 'relative', height: 18 }}>
          {ticks.map((tick, index) => (
            <span
              key={index}
              style={{ position: 'absolute', left: `${(index / ticks.length) * 100}%`, transform: 'translateX(-50%)', fontSize: 12, color: '#999' }}
            >
              {tick.format('MM-DD')}
            </span>
          ))}
        </div>
      </div>

      {rows.length === 0 ? (
        <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="还没有工作包" style={{ marginTop: 24 }} />
      ) : (
        rows.map((row) => (
          <div key={row.id} style={{ display: 'flex', alignItems: 'center', borderBottom: '1px solid #fafafa', padding: '6px 0' }}>
            <div style={{ width: 860, flexShrink: 0, display: 'flex', alignItems: 'center', fontSize: 13 }}>
              <span style={{ width: 300, flexShrink: 0, display: 'flex', flexDirection: 'column', overflow: 'hidden' }}>
                <span style={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                  <Typography.Link onClick={() => navigate(`/plans/${row.id}`)}>{row.name}</Typography.Link>
                  <Tag style={{ marginLeft: 6 }} color={PLAN_STATUS[row.status ?? ''] ?? 'default'}>{row.status ?? '—'}</Tag>
                </span>
                {row.description ? (
                  <Typography.Text type="secondary" ellipsis={{ tooltip: row.description }} style={{ fontSize: 12 }}>
                    {row.description}
                  </Typography.Text>
                ) : null}
              </span>
              <span style={{ width: 90 }}>
                <InputNumber
                  size="small" min={0} style={{ width: 76 }} disabled={!canManage}
                  value={row.effort ?? undefined} placeholder="人天"
                  onChange={(value) => void saveSchedule(row, { effort: (value as number) ?? undefined })}
                />
              </span>
              <span style={{ width: 165, paddingRight: 8 }}>
                <DatePicker.RangePicker
                  size="small" style={{ width: '100%' }} disabled={!canManage}
                  value={[range(row.startDate), range(row.endDate)]}
                  onChange={(value) => void saveSchedule(row, {
                    plannedStart: value?.[0]?.format('YYYY-MM-DD'), plannedEnd: value?.[1]?.format('YYYY-MM-DD'),
                  })}
                />
              </span>
              <span style={{ width: 165 }}>
                <DatePicker.RangePicker
                  size="small" style={{ width: '100%' }} disabled={!canManage}
                  value={[range(row.actualStart), range(row.actualEnd)]}
                  onChange={(value) => void saveSchedule(row, {
                    actualStart: value?.[0]?.format('YYYY-MM-DD'), actualEnd: value?.[1]?.format('YYYY-MM-DD'),
                  })}
                />
              </span>
              <span style={{ width: 140, paddingRight: 8 }}>
                <Select
                  size="small" style={{ width: '100%' }} allowClear placeholder="未归属" disabled={!canManage}
                  value={row.iterationId}
                  options={iterations.map((item) => ({ value: item.id, label: item.name }))}
                  onChange={(value) => void assignIteration(row.id, value)}
                />
              </span>
            </div>
            <div style={{ flex: 1, position: 'relative', height: 30 }}>
              {/* 计划条（浅） */}
              {(() => {
                const style = barStyle(row.startDate, row.endDate)
                return style ? (
                  <Tooltip title={`计划：${row.startDate} ~ ${row.endDate}`}>
                    <div style={{ position: 'absolute', top: 3, height: 10, borderRadius: 5, background: '#91caff', ...style }} />
                  </Tooltip>
                ) : null
              })()}
              {/* 实际条（实） */}
              {(() => {
                const style = barStyle(row.actualStart, row.actualEnd)
                return style ? (
                  <Tooltip title={`实际：${row.actualStart} ~ ${row.actualEnd}`}>
                    <div style={{ position: 'absolute', top: 16, height: 10, borderRadius: 5, background: '#1677ff', ...style }} />
                  </Tooltip>
                ) : null
              })()}
            </div>
          </div>
        ))
      )}

      <Modal
        title="新建工作包"
        open={creating}
        onCancel={() => setCreating(false)}
        onOk={() => form.submit()}
        destroyOnHidden
      >
        <Form form={form} layout="vertical" onFinish={create}>
          <Form.Item name="name" label="名称" rules={[{ required: true, message: '请输入名称' }]}>
            <Input id="name" placeholder="如：登录模块回归" />
          </Form.Item>
          <Form.Item name="description" label="描述" getValueFromEvent={(value: string) => value}>
            <MarkdownEditor />
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  )
}
