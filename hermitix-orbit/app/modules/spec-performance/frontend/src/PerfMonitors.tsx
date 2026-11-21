import { useCallback, useEffect, useMemo, useState } from 'react'
import { AutoComplete, Button, Card, Input, InputNumber, Modal, Popconfirm, Select, Space, Table, Typography, message } from 'antd'
import { DeleteOutlined, EditOutlined, NodeExpandOutlined, PlusOutlined } from '@ant-design/icons'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import { topoPathLabel } from './topoTree'
import type { TopoRow } from './topoTree'

/**
 * 一个**监控拓扑节点**（S-198）：被测系统的多级树——系统 → 模块 → 子模块 → … → 主机，任意深度。
 * 采集端点字段（ip/port/method/…）只在**主机**（叶子）有意义；结构节点留空。
 */
interface TopoNode extends TopoRow {
  description?: string
  ip?: string
  port?: number
  method?: string
  metricUrl?: string
  logPath?: string
  children?: TopoNode[]
}

/**
 * 层级标签的**兜底候选**（数据化：可自由填，这里只是下拉候选）。
 * 实际候选取自 `GET /perf-settings` 的 `monitorLevels`（`sys_config` 键 `perf.monitor.levels`，S-198）；
 * 读不到时才用这份内置兜底。
 */
const FALLBACK_KIND_OPTIONS = ['系统', '模块', '子模块', '主机', '中间件', '数据库', '缓存']

/** 新建/编辑弹窗的表单态。 */
interface Draft {
  id?: number
  parentId?: number
  kind: string
  name: string
  description?: string
  ip?: string
  port?: number
  method?: string
  metricUrl?: string
  logPath?: string
}

const emptyDraft = (parentId?: number): Draft => ({ parentId, kind: parentId ? '模块' : '系统', name: '' })

/** 扁平行 → 树（按 `parentId` 归并；空 children 置 undefined，免出展开箭头）。 */
function buildTree(flat: TopoNode[]): TopoNode[] {
  const map = new Map<number, TopoNode>()
  flat.forEach((node) => map.set(node.id, { ...node, children: [] }))
  const roots: TopoNode[] = []
  flat.forEach((node) => {
    const target = map.get(node.id)
    if (target === undefined) {
      return
    }
    const parent = node.parentId == null ? undefined : map.get(node.parentId)
    if (parent === undefined) {
      roots.push(target)
    } else {
      parent.children?.push(target)
    }
  })
  map.forEach((node) => {
    if (node.children?.length === 0) {
      node.children = undefined
    }
  })
  return roots
}

/**
 * 监控配置（顶部导航，**工作空间级**；路由 `/perf/monitors`）。
 *
 * <p>维护被测系统的**多级监控拓扑**（S-198）：一棵任意深度的树，节点即被监控对象；主机（叶子）
 * 挂采集端点。**增量 CRUD**（不是整表替换）——id 稳定，场景按节点 id 绑定、采集该节点**子树**的探针。</p>
 */
export default function PerfMonitors({ http, hasPermission }: PluginPageProps) {
  const canManage = hasPermission('scenario:manage')
  const [nodes, setNodes] = useState<TopoNode[]>([])
  const [loading, setLoading] = useState(false)
  /** 层级下拉候选（`perf.monitor.levels`；读不到用内置兜底） */
  const [kindOptions, setKindOptions] = useState<string[]>(FALLBACK_KIND_OPTIONS)
  const [busy, setBusy] = useState(false)
  const [draft, setDraft] = useState<Draft | null>(null)
  const [batchOpen, setBatchOpen] = useState(false)
  const [batchParent, setBatchParent] = useState<number | undefined>(undefined)
  const [batchText, setBatchText] = useState('')

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const [rows, settings] = await Promise.all([
        http.get<TopoNode[]>('/api/v1/monitor-topology').catch(() => [] as TopoNode[]),
        http.get<{ monitorLevels?: string }>('/api/v1/perf-settings').catch(() => ({} as { monitorLevels?: string })),
      ])
      setNodes(rows ?? [])
      const levels = (settings.monitorLevels ?? '').split(',').map((value) => value.trim()).filter(Boolean)
      setKindOptions(levels.length > 0 ? levels : FALLBACK_KIND_OPTIONS)
    } finally {
      setLoading(false)
    }
  }, [http])
  useEffect(() => { void load() }, [load])

  const tree = useMemo(() => buildTree(nodes), [nodes])
  const parentOptions = useMemo(
    () => nodes.map((node) => ({ value: node.id, label: topoPathLabel(node.id, nodes) })),
    [nodes],
  )

  async function submitDraft() {
    if (draft === null) {
      return
    }
    const name = draft.name.trim()
    if (name === '') {
      message.warning('节点名称不能为空')
      return
    }
    const body = { ...draft, name }
    setBusy(true)
    try {
      if (draft.id === undefined) {
        await http.post('/api/v1/monitor-topology', body)
      } else {
        await http.put(`/api/v1/monitor-topology/${draft.id}`, body)
      }
      setDraft(null)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  async function removeNode(node: TopoNode) {
    try {
      await http.del(`/api/v1/monitor-topology/${node.id}`)
      message.success('已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 批量添加主机：每行 `IP` / `IP:端口` / `名称,IP,端口`，落在选定的父节点下。 */
  async function applyBatch() {
    if (batchParent === undefined) {
      message.warning('请先选择父节点')
      return
    }
    const rows: Draft[] = []
    for (const line of batchText.split('\n')) {
      const parts = line.trim().split(/[,:：\s]+/).filter(Boolean)
      if (parts.length === 0) {
        continue
      }
      const port = parts.length >= 3 ? Number(parts[2]) : parts.length === 2 ? Number(parts[1]) : 9100
      rows.push({
        parentId: batchParent,
        kind: '主机',
        name: parts.length >= 3 ? parts[0] : parts[0],
        ip: parts.length >= 3 ? parts[1] : parts[0],
        port: Number.isFinite(port) && port > 0 ? port : 9100,
      })
    }
    if (rows.length === 0) {
      message.warning('没有解析出可添加的行')
      return
    }
    setBusy(true)
    try {
      await Promise.all(rows.map((row) => http.post('/api/v1/monitor-topology', row)))
      message.success(`已添加 ${rows.length} 台主机`)
      setBatchOpen(false)
      setBatchText('')
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  const isLeafDraft = draft !== null && draft.parentId !== undefined

  return (
    <Card
      title={<PageTitle text="监控配置" topic="spec-performance.monitors" />}
      loading={loading}
      extra={canManage && (
        <Button type="primary" icon={<PlusOutlined />} onClick={() => setDraft(emptyDraft())}>新增顶层系统</Button>
      )}
    >
      <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
        <Typography.Text type="secondary">
          按**多级拓扑**组织被测对象：系统 → 模块 → 子模块 → … → 主机（任意深度）。结构节点只作分组，
          主机（叶子）填 IP/端口等采集端点。场景可绑定**任一节点**，执行时采集该节点**子树**下的全部主机。
        </Typography.Text>
        {canManage && (
          <Space>
            <Button icon={<NodeExpandOutlined />} onClick={() => setBatchOpen(true)}>批量添加主机</Button>
          </Space>
        )}
        <Table<TopoNode>
          rowKey="id"
          size="small"
          dataSource={tree}
          pagination={false}
          defaultExpandAllRows
          columns={[
            { title: '节点', dataIndex: 'name', key: 'name', width: 320 },
            {
              title: '层级', dataIndex: 'kind', key: 'kind', width: 120,
              render: (kind: string) => kind || '—',
            },
            {
              title: '采集端点', key: 'endpoint',
              render: (_: unknown, row: TopoNode) => (row.ip ? `${row.ip}${row.port ? ':' + row.port : ''}` : '—'),
            },
            { title: '描述', dataIndex: 'description', key: 'description', render: (v?: string) => v || '—' },
            {
              title: '操作', key: 'actions', width: 200,
              render: (_: unknown, row: TopoNode) => (canManage && (
                <Space size={4}>
                  <Button type="link" icon={<PlusOutlined />}
                    onClick={() => setDraft(emptyDraft(row.id))}>子节点</Button>
                  <Button type="link" icon={<EditOutlined />}
                    onClick={() => setDraft({ ...row, kind: row.kind ?? '', parentId: row.parentId ?? undefined })}>编辑</Button>
                  <Popconfirm title={`删除「${row.name}」？`} onConfirm={() => void removeNode(row)}>
                    <Button type="link" danger icon={<DeleteOutlined />} />
                  </Popconfirm>
                </Space>
              )),
            },
          ]}
        />
      </Space>

      <Modal
        title={draft?.id === undefined ? '新增监控节点' : '编辑监控节点'}
        open={draft !== null}
        onCancel={() => setDraft(null)}
        onOk={() => void submitDraft()}
        confirmLoading={busy}
        okText="保存"
        destroyOnHidden
      >
        <Space orientation="vertical" size={10} style={{ display: 'flex', marginTop: 8 }}>
          <Input
            addonBefore="名称"
            value={draft?.name ?? ''}
            placeholder="如：核心账务系统 / 支付模块 / 10.1.13.63"
            onChange={(event) => setDraft((prev) => (prev === null ? prev : { ...prev, name: event.target.value }))}
          />
          <AutoComplete
            options={kindOptions.map((value) => ({ value }))}
            value={draft?.kind ?? ''}
            onChange={(value) => setDraft((prev) => (prev === null ? prev : { ...prev, kind: value }))}
          >
            <Input addonBefore="层级" placeholder="系统 / 模块 / 主机…（可自由填）" />
          </AutoComplete>
          <Select
            allowClear
            style={{ width: '100%' }}
            placeholder="父节点（留空 = 顶层系统）"
            options={parentOptions.filter((option) => option.value !== draft?.id)}
            value={draft?.parentId}
            onChange={(value) => setDraft((prev) => (prev === null ? prev : { ...prev, parentId: value }))}
          />
          {isLeafDraft && (
            <>
              <Input addonBefore="IP" value={draft?.ip ?? ''} placeholder="10.1.13.63（叶子主机才填）"
                onChange={(event) => setDraft((prev) => (prev === null ? prev : { ...prev, ip: event.target.value }))} />
              <InputNumber style={{ width: '100%' }} addonBefore="端口" value={draft?.port}
                placeholder="9100"
                onChange={(value) => setDraft((prev) => (prev === null ? prev : { ...prev, port: value ?? undefined }))} />
              <Input addonBefore="采集方式" value={draft?.method ?? ''} placeholder="拨采 / 指标拉取 / 日志尾随…"
                onChange={(event) => setDraft((prev) => (prev === null ? prev : { ...prev, method: event.target.value }))} />
            </>
          )}
          <Input addonBefore="描述" value={draft?.description ?? ''}
            onChange={(event) => setDraft((prev) => (prev === null ? prev : { ...prev, description: event.target.value }))} />
        </Space>
      </Modal>

      <Modal
        title="批量添加主机"
        open={batchOpen}
        onCancel={() => setBatchOpen(false)}
        onOk={() => void applyBatch()}
        confirmLoading={busy}
        okText="添加"
        destroyOnHidden
      >
        <Space orientation="vertical" size={10} style={{ display: 'flex', marginTop: 8 }}>
          <Select
            style={{ width: '100%' }}
            placeholder="挂到哪个节点下"
            options={parentOptions}
            value={batchParent}
            onChange={setBatchParent}
          />
          <Typography.Text type="secondary">
            每行一台：`IP`、`IP:端口` 或 `名称,IP,端口`（逗号 / 冒号 / 空格分隔）
          </Typography.Text>
          <Input.TextArea
            rows={6}
            style={{ fontFamily: 'monospace' }}
            value={batchText}
            onChange={(event) => setBatchText(event.target.value)}
            placeholder="10.1.13.63:9100"
          />
        </Space>
      </Modal>
    </Card>
  )
}
