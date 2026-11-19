import { useCallback, useEffect, useState } from 'react'
import { Button, Card, Drawer, Form, Input, List, Modal, Popconfirm, Space, Table, Tag, Typography, message } from 'antd'
import { DeleteOutlined, EditOutlined, HistoryOutlined, PlayCircleOutlined, PlusOutlined, SettingOutlined } from '@ant-design/icons'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import PerfPlanEditor from './PerfPlanEditor'
import PerfPurposeDrawer from './PerfPurposeDrawer'

/**
 * 性能测试 › **场景编排**（`/perf/orchestrations`）：把**已定义好的场景**组合成一条执行调度并执行。
 *
 * <p><b>S-160</b>：本页原叫「测试编排」，一个对象既定义场景又负责调度——现在**两层分开**：
 * **场景设计**（`/perf/scenes`，顶栏左邻）定义场景；本页只**引用**场景（`perf_orch_scene`），
 * 决定「跑哪些场景、什么顺序、与前一个串还是并行、各等多久」+ 触发方式（手动 / 定时一次 / cron）。</p>
 *
 * <p>到点或点「执行」后登记的执行任务，由**执行机**按资源池规则领取（见「压测引擎」页）；
 * 跑出来的记录挂在**这次编排运行**上（`perf_execution.plan_run_id`，S-154），去「测试记录」看。</p>
 *
 * <p><b>测试目的</b>（S-138 从「脚本设计」整块移来）：一次编排 = 一次压测，故目的（基准 / 负载 /
 * 容量 / 稳定性…）挂在本页——既做**编排列表的列**，也有「管理测试目的」维护**项目维度字典**。</p>
 */
interface Plan {
  id: number; name: string; description?: string; triggerType: string
  cronExpression?: string; scheduledAt?: string; status?: string
  creator?: string; createTime?: string
  /** 引用的场景数（后端一并带出，S-160） */
  sceneCount?: number
  /** 测试目的（本项目字典的策略名，S-138）：未分类即空 */
  purpose?: string
}

interface PlanRun {
  id: number; triggerType?: string; status?: string; operator?: string
  createTime?: string; executions?: number
}

const TRIGGER_LABEL: Record<string, string> = { MANUAL: '手动', ONCE: '定时一次', CRON: 'cron 周期' }

/** 运行状态 → 中文（与「测试记录」页同一口径，别一处中文一处英文） */
const RUN_STATUS_LABEL: Record<string, string> = {
  PENDING: '待执行', RUNNING: '执行中', DONE: '已完成', SUCCESS: '成功', FAILED: '失败', STOPPED: '已停止',
}
const RUN_STATUS_COLOR: Record<string, string> = {
  PENDING: 'default', RUNNING: 'processing', DONE: 'green', SUCCESS: 'green', FAILED: 'red', STOPPED: 'orange',
}

export default function PerfPlans({ http, hasPermission, user }: PluginPageProps) {
  const canManage = hasPermission('scenario:manage')
  const [plans, setPlans] = useState<Plan[]>([])
  /** S-155：勾选的行（批量删除用） */
  const [selected, setSelected] = useState<number[]>([])
  const [loading, setLoading] = useState(false)
  const [editorOpen, setEditorOpen] = useState(false)
  const [editingPlanId, setEditingPlanId] = useState<number | undefined>(undefined)
  const [runsFor, setRunsFor] = useState<Plan | null>(null)
  const [runs, setRuns] = useState<PlanRun[]>([])
  const [runsLoading, setRunsLoading] = useState(false)
  /** 测试目的字典管理抽屉（S-138，项目维度） */
  const [purposeOpen, setPurposeOpen] = useState(false)

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setPlans((await http.get<Plan[]>('/api/v1/perf-plans').catch(() => [] as Plan[])) ?? [])
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  /** **批量删除**（S-155）：逐条走既有单删，最后**汇总成功 / 失败**（不静默吞错）。 */
  async function bulkRemove() {
    if (selected.length === 0) {
      return
    }
    const results = await Promise.allSettled(selected.map((id) => http.del(`/api/v1/perf-plans/${id}`)))
    const failed = results.filter((result) => result.status === 'rejected').length
    if (failed > 0) {
      message.warning(`已删除 ${selected.length - failed} 条，${failed} 条失败`)
    } else {
      message.success(`已删除 ${selected.length} 条`)
    }
    setSelected([])
    await load()
  }

  async function runPlan(plan: Plan) {
    try {
      const result = await http.post<{ runId: number; executions: number }>(`/api/v1/perf-plans/${plan.id}/run`, {})
      message.success(`已登记执行（运行 #${result?.runId}，${result?.executions ?? 0} 个执行）——执行机领取后跑，结果去「测试记录」看`)
      await load()
      if (runsFor?.id === plan.id) {
        await openRuns(plan)
      }
    } catch (cause) {
      showError(cause)
    }
  }

  async function removePlan(plan: Plan) {
    try {
      await http.del(`/api/v1/perf-plans/${plan.id}`)
      message.success('编排已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function openRuns(plan: Plan) {
    setRunsFor(plan)
    setRunsLoading(true)
    try {
      setRuns((await http.get<PlanRun[]>(`/api/v1/perf-plans/${plan.id}/runs`).catch(() => [] as PlanRun[])) ?? [])
    } finally {
      setRunsLoading(false)
    }
  }

  const columns: DataTableColumn<Plan>[] = [
    {
      title: '编排名称', dataIndex: 'name', width: 240, sortable: true,
      render: (value: string, plan) => (
        <Space orientation="vertical" size={0}>
          <Typography.Text strong>{value}</Typography.Text>
          {plan.description
            ? <Typography.Text type="secondary" style={{ fontSize: 12 }}>{plan.description}</Typography.Text>
            : null}
        </Space>
      ),
    },
    {
      title: '测试目的', dataIndex: 'purpose', width: 110, sortable: true,
      render: (value?: string) => (value
        ? <Tag color="geekblue">{value}</Tag>
        : <Typography.Text type="secondary">未分类</Typography.Text>),
    },
    { title: '场景数', dataIndex: 'sceneCount', width: 90, sortable: true, render: (value?: number) => value ?? 0 },
    {
      title: '触发方式', key: 'trigger', width: 220,
      render: (_, plan) => (
        <Space size={6}>
          <Tag color={plan.triggerType === 'MANUAL' ? 'default' : 'blue'}>
            {TRIGGER_LABEL[plan.triggerType] ?? plan.triggerType}
          </Tag>
          {plan.triggerType === 'ONCE' && plan.scheduledAt
            ? <Typography.Text type="secondary" style={{ fontSize: 12 }}>{plan.scheduledAt}</Typography.Text>
            : null}
          {plan.triggerType === 'CRON' && plan.cronExpression
            ? <Typography.Text type="secondary" style={{ fontSize: 12 }}>{plan.cronExpression}</Typography.Text>
            : null}
        </Space>
      ),
    },
    { title: '创建人', dataIndex: 'creator', width: 110, render: (value?: string) => value || '—' },
    { title: '创建时间', dataIndex: 'createTime', width: 170, sortable: true, render: (value?: string) => value || '—' },
    {
      title: '操作', key: 'actions', width: 260, fixed: 'right', alwaysShow: true, resizable: false,
      render: (_, plan) => (
        <Space size={4}>
          {canManage && (
            <Button type="link" icon={<PlayCircleOutlined />} onClick={() => void runPlan(plan)}>执行</Button>
          )}
          <Button type="link" icon={<HistoryOutlined />} onClick={() => void openRuns(plan)}>历史</Button>
          {canManage && (
            <Button type="link" icon={<EditOutlined />}
              onClick={() => { setEditingPlanId(plan.id); setEditorOpen(true) }}>编辑</Button>
          )}
          {canManage && (
            <Popconfirm title="删除该编排？" onConfirm={() => void removePlan(plan)}>
              <Button type="link" danger icon={<DeleteOutlined />}>删除</Button>
            </Popconfirm>
          )}
        </Space>
      ),
    },
  ]

  return (
    <Card
      // 页级 Card **不传 size**：antd 的 small 会连标题字号一起缩小，与同模块其它页
      // （测试场景 / 测试记录 / 资源池…）看起来像两套字体。全平台 43 处默认 vs 7 处 small，
      // 这里跟着多数派。
      title={<PageTitle text="场景编排" topic="spec-performance.plans" />}
      extra={canManage && (
        <Space>
          {selected.length > 0 && (
            <Popconfirm title={`删除所选 ${selected.length} 条？`} onConfirm={() => void bulkRemove()}>
              <Button danger>批量删除（{selected.length}）</Button>
            </Popconfirm>
          )}
          <Button icon={<SettingOutlined />} onClick={() => setPurposeOpen(true)}>管理测试目的</Button>
          <Button type="primary" icon={<PlusOutlined />}
            onClick={() => { setEditingPlanId(undefined); setEditorOpen(true) }}>新建场景编排</Button>
        </Space>
      )}
    >
      <DataTable tableKey="perf.plans" user={user} rowKey="id" size="small" columns={columns}
        dataSource={plans} loading={loading} pagination={false}
        rowSelection={{
          selectedRowKeys: selected,
          onChange: (keys) => setSelected(keys as number[]),
        }} />

      {/* 新建 / 编辑：复用同一套编排编辑器（给 planId 即编辑） */}
      <PerfPlanEditor
        http={http}
        open={editorOpen}
        canManage={canManage}
        planId={editingPlanId}
        onClose={() => setEditorOpen(false)}
        onCreated={() => void load()}
      />

      {/* 运行历史 */}
      <Drawer
        title={runsFor ? `运行历史：${runsFor.name}` : '运行历史'}
        open={runsFor !== null}
        onClose={() => setRunsFor(null)}
        width={720}
      >
        <Table
          size="small"
          rowKey="id"
          loading={runsLoading}
          dataSource={runs}
          pagination={false}
          locale={{ emptyText: '还没有运行记录' }}
          columns={[
            { title: '运行', dataIndex: 'id', width: 80, render: (value: number) => `#${value}` },
            {
              title: '触发方式', dataIndex: 'triggerType', width: 110,
              render: (value?: string) => TRIGGER_LABEL[value ?? ''] ?? value ?? '—',
            },
            {
              title: '状态', dataIndex: 'status', width: 110,
              render: (value?: string) => (
                <Tag color={RUN_STATUS_COLOR[value ?? ''] ?? 'default'}>
                  {RUN_STATUS_LABEL[value ?? ''] ?? value ?? '—'}
                </Tag>
              ),
            },
            // 一次运行产生的**执行数**（＝该编排里被跑的场景数）；旧标签写「脚本数」名不副实
            { title: '执行数', dataIndex: 'executions', width: 90, render: (value?: number) => value ?? '—' },
            { title: '触发人', dataIndex: 'operator', width: 110, render: (value?: string) => value || '—' },
            { title: '时间', dataIndex: 'createTime', render: (value?: string) => value || '—' },
          ]}
        />
      </Drawer>

      {/* 测试目的字典管理（S-138，项目维度）：一次编排一种策略，字典入口就在编排页 */}
      <PerfPurposeDrawer http={http} open={purposeOpen} onClose={() => setPurposeOpen(false)} />
    </Card>
  )
}
