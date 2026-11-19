import { useCallback, useEffect, useState } from 'react'
import { Button, Card, Modal, Popconfirm, Select, Space, Tag, Typography, message } from 'antd'
import { DeploymentUnitOutlined, EditOutlined, PlusOutlined } from '@ant-design/icons'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import PerfSceneEditor from './PerfSceneEditor'
import PerfPlanEditor from './PerfPlanEditor'
import { topoPathLabel } from './topoTree'
import type { TopoRow } from './topoTree'

/**
 * 性能测试 → **场景设计**（`/perf/scenes`）：定义**测试场景**——由哪些脚本、按什么串/并行、
 * 用哪个引擎·资源池·延时。
 *
 * <p><b>S-160</b>：本页由原「测试编排」**收窄**而来。原页一个对象既定义场景、又负责调度执行，
 * 现在两件事分开：**场景设计**（本页）只管把场景定义好；**场景编排**（`/perf/orchestrations`，
 * 顶栏紧邻本页右侧）把场景组合成执行调度（顺序 / 排队 / 定时 / 触发执行）。</p>
 *
 * <p>场景**独立于编排**（`perf_plan_group`）：同一个场景可被**多个编排引用**——被引用时不许删
 * （先在编排里解除引用），提示会说明被几处引用。</p>
 */
interface Scene {
  id: number
  name: string
  description?: string
  /** 场景**内脚本之间**的顺序 / 并行（0 顺序 / 1 并行） */
  scriptParallel?: number
  engine?: string
  runtime?: string
  poolId?: number
  delaySec?: number
  /** 绑定的**监控拓扑节点** id（S-198）：空 = 不采集被测机 */
  monitorNodeId?: number
  /** 脚本行数（后端带出） */
  scriptCount?: number
  creator?: string
  createTime?: string
  updateTime?: string
}

export default function PerfScenes({ http, hasPermission, user }: PluginPageProps) {
  const [rows, setRows] = useState<Scene[]>([])
  const [loading, setLoading] = useState(false)
  /** 监控拓扑扁平行（S-198，列表里把 monitorNodeId 显示成路径） */
  const [topoNodes, setTopoNodes] = useState<TopoRow[]>([])
  /** 编辑器：编辑某条（给 id）或新建（不给） */
  const [editorOpen, setEditorOpen] = useState(false)
  const [editingId, setEditingId] = useState<number | undefined>(undefined)
  /** 「加入编排」：选一个已有编排追加**本场景**；没有编排时直接开「新建编排」（带上本场景） */
  const [joinScene, setJoinScene] = useState<Scene | null>(null)
  const [joinPlans, setJoinPlans] = useState<{ id: number, name: string }[]>([])
  const [joinPlanId, setJoinPlanId] = useState<number | undefined>(undefined)
  const [joining, setJoining] = useState(false)
  const [newPlanSeed, setNewPlanSeed] = useState<Scene | null>(null)

  const canManage = hasPermission('scenario:manage')
  // T-3 第六批：批量删除选中集（同前五批模式）
  const [selectedIds, setSelectedIds] = useState<number[]>([])

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const [scenes, topo] = await Promise.all([
        http.get<Scene[]>('/api/v1/perf-scenes'),
        http.get<TopoRow[]>('/api/v1/monitor-topology').catch(() => [] as TopoRow[]),
      ])
      setRows(scenes ?? [])
      setTopoNodes(topo ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  async function remove(scene: Scene) {
    try {
      await http.del(`/api/v1/perf-scenes/${scene.id}`)
      message.success('场景已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** T-3 批量删除：逐条删，allSettled 兜底——被编排引用的场景后端会拒删，部分失败如实报数 */
  async function batchRemove() {
    const results = await Promise.allSettled(selectedIds.map((id) => http.del(`/api/v1/perf-scenes/${id}`)))
    const ok = results.filter((r) => r.status === 'fulfilled').length
    const fail = results.length - ok
    message.success(`已删除 ${ok} 个场景${fail > 0 ? `，失败 ${fail} 个（多为在用保护）` : ''}`)
    setSelectedIds([])
    await load()
  }

  /** 「加入编排」：把本**场景**追加到某个编排（没有编排则新建一个带上它）。 */
  async function openJoin(scene: Scene) {
    setJoinPlanId(undefined)
    const plans = (await http.get<{ id: number, name: string }[]>('/api/v1/perf-plans')
      .catch(() => [])) ?? []
    if (plans.length === 0) {
      setNewPlanSeed(scene)   // 还没有编排 → 直接新建，把本场景带进去
      return
    }
    setJoinPlans(plans)
    setJoinScene(scene)
  }

  async function submitJoin() {
    if (!joinScene || !joinPlanId) {
      message.warning('请选择要加入的编排')
      return
    }
    setJoining(true)
    try {
      const detail = await http.get<{
        name: string, description?: string, purpose?: string, triggerType?: string,
        cronExpression?: string, scheduledAt?: string,
        scenes?: { sceneId: number, mode?: string, waitSec?: number }[]
      }>(`/api/v1/perf-plans/${joinPlanId}`)
      const scenes = [
        ...(detail.scenes ?? []).map((item) => ({
          sceneId: item.sceneId,
          mode: item.mode === 'PARALLEL' ? 'PARALLEL' : 'SERIAL',
          waitSec: item.waitSec ?? 0,
        })),
        { sceneId: joinScene.id, mode: 'SERIAL', waitSec: 0 },
      ]
      await http.put(`/api/v1/perf-plans/${joinPlanId}`, {
        name: detail.name, description: detail.description, purpose: detail.purpose,
        triggerType: detail.triggerType ?? 'MANUAL',
        cronExpression: detail.cronExpression, scheduledAt: detail.scheduledAt, scenes,
      })
      message.success(`已把场景「${joinScene.name}」加入编排「${detail.name}」`)
      setJoinScene(null)
    } catch (cause) {
      showError(cause)
    } finally {
      setJoining(false)
    }
  }

  const columns: DataTableColumn<Scene>[] = [
    {
      title: '场景名称', dataIndex: 'name', width: 260, sortable: true,
      render: (value: string, row) => (
        <Space orientation="vertical" size={0}>
          <Typography.Link onClick={() => { setEditingId(row.id); setEditorOpen(true) }}>{value}</Typography.Link>
          {row.description
            ? <Typography.Text type="secondary" style={{ fontSize: 12 }}>{row.description}</Typography.Text>
            : null}
        </Space>
      ),
    },
    {
      // 场景**内脚本之间**的顺序/并行（场景自身属性，不是它在这场编排里的位置）
      title: '脚本执行方式', key: 'scriptParallel', width: 130,
      render: (_: unknown, row: Scene) => (row.scriptParallel === 1
        ? <Tag color="orange">并行</Tag>
        : <Tag>顺序</Tag>),
    },
    {
      title: '脚本数', dataIndex: 'scriptCount', width: 90, align: 'right' as const, sortable: true,
      render: (value?: number) => value ?? 0,
    },
    {
      // 绑定的监控拓扑节点（S-198）：显示「系统 / 模块 / 主机」路径；未绑定 = 执行时不采集被测机
      title: '被监控系统', key: 'monitorNodeId', width: 220,
      render: (_: unknown, row: Scene) => (row.monitorNodeId
        ? topoPathLabel(row.monitorNodeId, topoNodes) || '—'
        : <Typography.Text type="secondary">未绑定</Typography.Text>),
    },
    { title: '创建人', dataIndex: 'creator', width: 110, sortable: true, render: (value?: string) => value || '—' },
    { title: '更新时间', dataIndex: 'updateTime', width: 170, sortable: true, render: (value?: string) => value || '—' },
    {
      title: '操作', key: 'actions', width: 240, fixed: 'right' as const, resizable: false, alwaysShow: true,
      render: (_: unknown, row: Scene) => (
        <Space size={4}>
          <Button type="link" icon={<EditOutlined />}
            onClick={() => { setEditingId(row.id); setEditorOpen(true) }}>
            {canManage ? '编辑' : '查看'}
          </Button>
          {canManage && (
            <Button type="link" icon={<DeploymentUnitOutlined />} onClick={() => void openJoin(row)}>加入编排</Button>
          )}
          {canManage && (
            <Popconfirm title="删除该场景？被编排引用时不能删。" onConfirm={() => void remove(row)}>
              <Button type="link" danger>删除</Button>
            </Popconfirm>
          )}
        </Space>
      ),
    },
  ]

  return (
    <Card
      title={<PageTitle text="场景设计" topic="spec-performance.scenes" />}
      extra={canManage && (
        <Space size={8}>
          {selectedIds.length > 0 && (
            <Popconfirm title={`确认删除选中的 ${selectedIds.length} 个场景？`} onConfirm={() => void batchRemove()}>
              <Button danger>批量删除（{selectedIds.length}）</Button>
            </Popconfirm>
          )}
          <Button type="primary" icon={<PlusOutlined />}
            onClick={() => { setEditingId(undefined); setEditorOpen(true) }}>新建场景</Button>
        </Space>
      )}
    >
      <DataTable<Scene>
        tableKey="perf.scenes"
        user={user}
        rowKey="id"
        rowSelection={{ selectedRowKeys: selectedIds, onChange: (keys) => setSelectedIds(keys as number[]) }}
        size="small"
        loading={loading}
        dataSource={rows}
        columns={columns}
        search={{ placeholder: '搜索场景名称 / 描述', localFields: ['name', 'description', 'creator'] }}
        pagination={{ pageSize: 20, showSizeChanger: false, showTotal: (total) => `共 ${total} 条` }}
      />

      {/* 新建 / 编辑：同一个场景编辑器（给 sceneId 即编辑） */}
      <PerfSceneEditor
        http={http}
        open={editorOpen}
        canManage={canManage}
        sceneId={editingId}
        onClose={() => setEditorOpen(false)}
        onSaved={() => void load()}
      />

      {/* 加入编排：**场景**才是编排的引用单位（脚本不直接挂编排，S-192） */}
      <Modal
        title="加入场景编排"
        open={joinScene !== null}
        onCancel={() => setJoinScene(null)}
        confirmLoading={joining}
        okText="加入"
        onOk={() => void submitJoin()}
        destroyOnHidden
      >
        <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
          <Typography.Text type="secondary">
            把场景「{joinScene?.name}」追加为所选编排的最后一块；编排的增删改与执行去「场景编排」页。
          </Typography.Text>
          <Select
            style={{ width: '100%' }}
            placeholder="选择要加入的编排"
            value={joinPlanId}
            options={joinPlans.map((plan) => ({ value: plan.id, label: plan.name }))}
            onChange={(value: number) => setJoinPlanId(value)}
          />
        </Space>
      </Modal>

      {/* 还没有编排时：直接新建一个编排，把本场景带进去 */}
      <PerfPlanEditor
        http={http}
        open={newPlanSeed !== null}
        canManage={canManage}
        seedSceneId={newPlanSeed?.id}
        seedSceneName={newPlanSeed?.name}
        onClose={() => setNewPlanSeed(null)}
        onCreated={() => setNewPlanSeed(null)}
      />
    </Card>
  )
}
