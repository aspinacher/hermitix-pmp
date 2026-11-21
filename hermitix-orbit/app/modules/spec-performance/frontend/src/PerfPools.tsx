import { useCallback, useEffect, useState } from 'react'
import { Button, Card, Form, Input, InputNumber, Modal, Popconfirm, Radio, Select, Space, Table, Tag, Tooltip,
  Typography, message,
} from 'antd'
import { ClusterOutlined, PlusOutlined, ReloadOutlined } from '@ant-design/icons'
import { PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 性能测试 › **资源池**（`/perf/pools`）：执行机怎么分组、怎么调度。
 *
 * <p><b>P5/S-215 池合并</b>：池的结构资产在 ops 域（`ops_pool` / `ops_pool_node` /
 * `ops_pool_sched`），本页是它的 **PERF 域视图**——数据源走 ops 平台接口
 * （`/api/v1/ops/pools?domain=PERF`），维护经 ops 的 CRUD（需 `ops:action`）。
 * 本页只管**平台档**（全局共享）的 PERF 池；项目独享档在 ops「设备与资源」（有项目上下文）。</p>
 *
 * <p>一个池 = 「拿哪几台机器压 + 怎么派活」。**两种调度模式**（这就是"有控制机 / 无控制机"的落点）：</p>
 * <ul>
 *   <li><b>无控制机（直连，默认）</b>：平台把作业**直接派给池内任意一台**执行机——不需要额外端口与网络放通，
 *       机器各自领活、各自回传。</li>
 *   <li><b>有控制机（主从）</b>：池内选**一台控制机**，平台**只把作业派给它**；其余机器作为执行机由它驱动
 *       （JMeter 主从：控制机 `-R` 指向执行机）。</li>
 * </ul>
 *
 * <p>另外两项：**分配策略**（轮询 / 最少忙 / 独占）与**池容量**（同时跑的作业数上限，满了**排队**而不是失败）。</p>
 */
interface PoolMember {
  nodeId: number; role: string
}
interface Pool {
  id: number; name: string; description?: string
  nodeKind?: string; scope: string
  mode?: string; strategy?: string; maxConcurrency?: number
  nodeIds?: number[]; members?: PoolMember[]; updateTime?: string
}
interface NodeOption { id: number; name: string; status?: string }

const MODE_META: Record<string, { label: string; color: string; hint: string }> = {
  DIRECT: {
    label: '无控制机（直连）', color: 'blue',
    hint: '平台把作业直接派给池内任意一台执行机',
  },
  MASTER_SLAVE: {
    label: '有控制机（主从）', color: 'purple',
    hint: '平台只派给控制机，其余机器由它驱动',
  },
}
const STRATEGY_LABEL: Record<string, string> = {
  ROUND_ROBIN: '轮询', LEAST_BUSY: '最少忙', EXCLUSIVE: '独占',
}

export default function PerfPools({ http, hasPermission }: PluginPageProps) {
  // P5/S-215：池维护权统一走 ops 的 `ops:action`（本页是 ops 池的 PERF 域视图）
  const canManage = hasPermission('ops:action')
  const [pools, setPools] = useState<Pool[]>([])
  const [nodes, setNodes] = useState<NodeOption[]>([])
  const [loading, setLoading] = useState(false)
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<Pool | null>(null)
  const [saving, setSaving] = useState(false)
  const [mode, setMode] = useState('DIRECT')
  const [form] = Form.useForm()

  const load = useCallback(async () => {
    setLoading(true)
    try {
      // 单一数据源：ops 池（PERF 域）。作用域 PLATFORM（全局共享）/ TYPE / PROJECT 靠行内 scope 区分；
      // 无 ops:view 的用户拿到空列表（catch 兜底）——池管理在 ops「设备与资源」里也能做。
      const rows = (await http.get<Pool[]>('/api/v1/ops/pools?domain=PERF').catch(() => [] as Pool[])) ?? []
      setPools(rows)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => {
    void load()
    // 可入池的执行机节点（执行监控里注册的节点）
    http.get<NodeOption[]>('/api/v1/nodes').then((rows) => setNodes(rows ?? [])).catch(() => setNodes([]))
  }, [http, load])

  useEffect(() => {
    if (!open) return
    if (editing) {
      const members = editing.members ?? []
      const controller = members.find((member) => member.role === 'CONTROLLER')
      form.setFieldsValue({
        name: editing.name, description: editing.description,
        mode: editing.mode ?? 'DIRECT', strategy: editing.strategy ?? 'LEAST_BUSY',
        maxConcurrency: editing.maxConcurrency ?? 0,
        nodeIds: editing.nodeIds ?? members.map((member) => member.nodeId),
        controllerNodeId: controller?.nodeId,
      })
      setMode(editing.mode ?? 'DIRECT')
    } else {
      form.resetFields()
      form.setFieldsValue({ mode: 'DIRECT', strategy: 'LEAST_BUSY', maxConcurrency: 0, nodeIds: [] })
      setMode('DIRECT')
    }
  }, [open, editing])

  // S-298：表单填充改在**弹窗打开后**执行（useEffect 时序）——destroyOnHidden 下
  // 「先 setFieldsValue 再 setOpen」打的是未连接的 form 实例（antd 报警）。
  function openForm(pool?: Pool) {
    setEditing(pool ?? null)
    setOpen(true)
  }

  async function submit(values: Record<string, unknown>) {
    const nodeIds = (values.nodeIds as number[] | undefined) ?? []
    const controllerNodeId = values.controllerNodeId as number | undefined
    if (values.mode === 'MASTER_SLAVE' && (!controllerNodeId || !nodeIds.includes(controllerNodeId))) {
      message.warning('「有控制机」模式要从**已选的机器**里指定一台控制机')
      return
    }
    setSaving(true)
    try {
      // P5/S-215：一律走 ops CRUD；PERF 域 + 平台档（本页无项目上下文，项目独享档在 ops 设备与资源建）
      const body = {
        name: values.name, description: values.description,
        domains: 'PERF', form: 'NONE', scope: 'PLATFORM',
        mode: values.mode, strategy: values.strategy, maxConcurrency: values.maxConcurrency ?? 0,
        nodeIds,
        controllerNodeId,
      }
      if (editing) {
        await http.put(`/api/v1/ops/pools/${editing.id}`, body)
      } else {
        await http.post('/api/v1/ops/pools', body)
      }
      message.success('已保存')
      setOpen(false)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  async function remove(pool: Pool) {
    try {
      await http.del(`/api/v1/ops/pools/${pool.id}`)
      message.success('已删除（用到它的场景回到「不指定池」）')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 成员展示：主从模式下「控制机 → 执行机们」（合并后成员只有 id，名字用占位） */
  const memberText = (pool: Pool) => {
    const members = pool.members ?? []
    const controller = members.find((member) => member.role === 'CONTROLLER')
    const workers = members.filter((member) => member.role !== 'CONTROLLER')
    const nameOf = (member: PoolMember) => `节点 ${member.nodeId}`
    if ((pool.mode ?? 'DIRECT') === 'MASTER_SLAVE' && controller) {
      return (
        <Space size={4} wrap>
          <Tag color="purple">{nameOf(controller)}（控制机）</Tag>
          {workers.length === 0
            ? <Typography.Text type="secondary">无执行机</Typography.Text>
            : <Typography.Text type="secondary">→ {workers.map(nameOf).join('、')}</Typography.Text>}
        </Space>
      )
    }
    return members.length === 0
      ? <Typography.Text type="secondary">（空池：任何执行机都能接）</Typography.Text>
      : <Space size={4} wrap>{members.map((member) => <Tag key={member.nodeId}>{nameOf(member)}</Tag>)}</Space>
  }

  return (
    <Card
      size="small"
      title={<PageTitle text="压测引擎" topic="spec-performance.pools" />}
      extra={<Space size={4}>
        <Button size="small" icon={<ReloadOutlined />} loading={loading} onClick={() => void load()} />
        {canManage && <Button size="small" type="primary" icon={<PlusOutlined />} onClick={() => openForm()}>新建资源池（全局共享）</Button>}
      </Space>}>
      <Table
        size="small"
        rowKey="id"
        loading={loading}
        dataSource={pools}
        pagination={false}
        locale={{ emptyText: '还没有资源池——场景不选池时，任何执行机都能接作业（池管理需 ops:action 权限）' }}
        columns={[
          {
            title: '作用域', dataIndex: 'scope', width: 90,
            render: (value: string) => (value === 'PLATFORM'
              ? <Tag color="gold">全局</Tag>
              : <Tag>{value === 'TYPE' ? '项目' : value}</Tag>),
          },
          { title: '资源池', dataIndex: 'name', width: 180 },
          { title: '说明', dataIndex: 'description', ellipsis: true, minWidth: 180 },
          {
            title: '调度模式', dataIndex: 'mode', width: 190,
            render: (value: string | undefined) => (
              <Tooltip title={MODE_META[value ?? 'DIRECT']?.hint}>
                <Tag color={MODE_META[value ?? 'DIRECT']?.color ?? 'default'}>{MODE_META[value ?? 'DIRECT']?.label ?? (value ?? 'DIRECT')}</Tag>
              </Tooltip>
            ),
          },
          {
            title: '分配策略', dataIndex: 'strategy', width: 110,
            render: (value: string | undefined) => STRATEGY_LABEL[value ?? 'LEAST_BUSY'] ?? (value ?? 'LEAST_BUSY'),
          },
          {
            title: '池容量', dataIndex: 'maxConcurrency', width: 100,
            render: (value: number | undefined) => ((value ?? 0) > 0 ? `${value} 个作业` : '不限'),
          },
          { title: '成员', key: 'members', render: (_, pool: Pool) => memberText(pool) },
          ...(canManage ? [{
            title: '操作', key: 'actions', width: 130,
            render: (_: unknown, pool: Pool) => (
              <Space size={4}>
                <Button type="link" onClick={() => openForm(pool)}>编辑</Button>
                <Popconfirm title="删除该资源池？用到它的场景会回到「不指定池」" onConfirm={() => void remove(pool)}>
                  <Button type="link" danger>删除</Button>
                </Popconfirm>
              </Space>
            ),
          }] : []),
        ]}
      />

      <Modal
        title={editing ? `编辑资源池：${editing.name}` : '新建资源池（全局共享）'}
        open={open}
        onCancel={() => setOpen(false)}
        confirmLoading={saving}
        onOk={() => form.submit()}
        width={680}
        destroyOnHidden
      >
        <Form form={form} layout="vertical" onFinish={submit}>
          <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
            本页新建的是**全局共享**的 PERF 池（任何项目的场景都能绑定）；要建项目独享池请到 ops「设备与资源」。
          </Typography.Paragraph>
          <Space size={12} style={{ display: 'flex' }}>
            <Form.Item name="name" label="名称" rules={[{ required: true, message: '请输入名称' }]} style={{ flex: 1 }}>
              <Input id="name" placeholder="如 压测机池-1" />
            </Form.Item>
            <Form.Item name="maxConcurrency" label="池容量（同时跑的作业数，0=不限）" style={{ width: 220 }}>
              <InputNumber id="maxConcurrency" min={0} style={{ width: '100%' }} />
            </Form.Item>
          </Space>

          <Form.Item name="mode" label="调度模式" rules={[{ required: true }]}>
            <Radio.Group onChange={(event) => setMode(event.target.value as string)}>
              <Space orientation="vertical" size={6}>
                <Radio value="DIRECT">
                  <Space size={6}>
                    <Tag color="blue"><ClusterOutlined /> 无控制机（直连）</Tag>
                    <Typography.Text type="secondary">平台把作业直接派给池内任意执行机（无需额外端口与网络放通）</Typography.Text>
                  </Space>
                </Radio>
                <Radio value="MASTER_SLAVE">
                  <Space size={6}>
                    <Tag color="purple"><ClusterOutlined /> 有控制机（主从）</Tag>
                    <Typography.Text type="secondary">
                      平台只派给控制机，其余机器由它驱动（JMeter 主从：控制机 <Typography.Text code>-R</Typography.Text> 指向执行机；
                      需执行机侧装好 jmeter-server 并放通 RMI 端口）
                    </Typography.Text>
                  </Space>
                </Radio>
              </Space>
            </Radio.Group>
          </Form.Item>

          <Form.Item name="strategy" label="分配策略" tooltip="独占 = 同一池同一时刻只跑一个作业">
            <Select id="strategy" style={{ width: 220 }}
              options={[
                { value: 'LEAST_BUSY', label: '最少忙（默认）' },
                { value: 'ROUND_ROBIN', label: '轮询' },
                { value: 'EXCLUSIVE', label: '独占' },
              ]} />
          </Form.Item>

          <Form.Item name="nodeIds" label="池内机器"
            tooltip="只列「执行监控」里已注册的节点；空池 = 任何执行机都能接">
            <Select id="nodeIds" mode="multiple" placeholder="选择执行机节点"
              options={nodes.map((node) => ({ value: node.id, label: `${node.name}（${node.status ?? '未知'}）` }))} />
          </Form.Item>

          {mode === 'MASTER_SLAVE' && (
            <Form.Item name="controllerNodeId" label="控制机" rules={[{ required: true, message: '请指定一台控制机' }]}
              tooltip="从上面已选的机器里指定一台当控制机（其余自动算执行机）">
              <Select id="controllerNodeId" placeholder="选一台当控制机"
                options={((form.getFieldValue('nodeIds') as number[] | undefined) ?? []).map((id) => ({
                  value: id, label: `节点 ${id}`,
                }))} />
            </Form.Item>
          )}
        </Form>
      </Modal>
    </Card>
  )
}