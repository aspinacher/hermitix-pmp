import { useCallback, useEffect, useState } from 'react'
import { Button, Card, Input, InputNumber, Modal, Popconfirm, Select, Space, Switch, Table, Tag, Typography, message } from 'antd'
import { DeleteOutlined, EditOutlined, PlusOutlined } from '@ant-design/icons'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 混沌演练 → **演练场景**（`/chaos/scenarios`，S-147 P1）：一次故障注入的定义——
 * 故障类型 + 目标 + 注入参数 + 稳态假设 + 爆炸半径。
 *
 * <p>场景只做「定义」，不真注入（dry-run 只校验目标可达 + 参数合法 + 稳态可采）。
 * 真正执行归「演练计划」（P3，需执行闭环，见 S-28 / S-13b）。</p>
 */
interface Scenario {
  id: number
  name: string
  description?: string
  faultType?: string
  targetType?: string
  targetIds?: any
  injectParams?: any
  steadyState?: any
  blastRadius?: number
  enabled?: number
  creator?: string
  createTime?: string
  updateTime?: string
  targetCount?: number
}

export default function ChaosScenes({ http, hasPermission }: PluginPageProps) {
  const [rows, setRows] = useState<Scenario[]>([])
  const [loading, setLoading] = useState(false)
  const [editorOpen, setEditorOpen] = useState(false)
  const [editingId, setEditingId] = useState<number | undefined>(undefined)

  const canManage = hasPermission('chaos:manage')

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<Scenario[]>('/api/v1/chaos-scenarios')) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  async function remove(scenario: Scenario) {
    try {
      await http.del(`/api/v1/chaos-scenarios/${scenario.id}`)
      message.success('场景已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  const columns: DataTableColumn<Scenario>[] = [
    {
      title: '场景名称', dataIndex: 'name', width: 220, sortable: true,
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
      title: '故障类型', dataIndex: 'faultType', width: 120,
      render: (value?: string) => <Tag color="geekblue">{value || '—'}</Tag>,
    },
    {
      title: '目标类型', dataIndex: 'targetType', width: 110,
      render: (value?: string) => <Tag>{value || '—'}</Tag>,
    },
    {
      title: '爆炸半径', dataIndex: 'blastRadius', width: 100, align: 'right' as const,
      render: (value?: number) => value ?? '—',
    },
    {
      title: '目标数', dataIndex: 'targetCount', width: 90, align: 'right' as const,
      render: (value?: number) => value ?? 0,
    },
    {
      title: '启用', dataIndex: 'enabled', width: 90,
      render: (value?: number) => <Tag color={value === 1 ? 'green' : 'default'}>{value === 1 ? '启用' : '禁用'}</Tag>,
    },
    {
      title: '操作', key: 'actions', width: 170, fixed: 'right' as const, resizable: false, alwaysShow: true,
      render: (_: unknown, row: Scenario) => (
        <Space size={4}>
          <Button type="link" icon={<EditOutlined />}
            onClick={() => { setEditingId(row.id); setEditorOpen(true) }}>
            {canManage ? '编辑' : '查看'}
          </Button>
          {canManage && (
            <Popconfirm title="删除该演练场景？" onConfirm={() => void remove(row)}>
              <Button type="link" danger>删除</Button>
            </Popconfirm>
          )}
        </Space>
      ),
    },
  ]

  return (
    <Card
      title={<PageTitle text="演练场景" topic="chaos.scenarios" />}
      extra={canManage && (
        <Button type="primary" icon={<PlusOutlined />}
          onClick={() => { setEditingId(undefined); setEditorOpen(true) }}>新建场景</Button>
      )}
    >
      <DataTable<Scenario>
        tableKey="chaos.scenarios"
        user={{ hasPermission } as any}
        rowKey="id"
        size="small"
        loading={loading}
        dataSource={rows}
        columns={columns}
        search={{ placeholder: '搜索场景名称 / 故障类型', localFields: ['name', 'faultType', 'description'] }}
        pagination={{ pageSize: 20, showSizeChanger: false, showTotal: (total) => `共 ${total} 条` }}
      />
      <ChaosScenarioEditor
        http={http}
        open={editorOpen}
        canManage={canManage}
        scenarioId={editingId}
        onClose={() => setEditorOpen(false)}
        onSaved={() => void load()}
      />
    </Card>
  )
}

/**
 * 演练场景编辑器（弹窗）：新建 / 编辑一个演练场景。
 *
 * <p>提交落到 `POST/PUT .../chaos-scenarios`，与后端 `ChaosScenarioHandler` 形状一致。</p>
 */
interface ChaosScenarioEditorProps {
  http: PluginPageProps['http']
  open: boolean
  canManage: boolean
  scenarioId?: number
  onClose(): void
  onSaved(): void
}

export function ChaosScenarioEditor({ http, open, canManage, scenarioId, onClose, onSaved }: ChaosScenarioEditorProps) {
  const [name, setName] = useState('')
  const [description, setDescription] = useState('')
  const [faultType, setFaultType] = useState('')
  const [targetType, setTargetType] = useState('HOST')
  const [targetIds, setTargetIds] = useState<string>('')
  const [injectParams, setInjectParams] = useState('{}')
  const [steadyState, setSteadyState] = useState('')
  const [blastRadius, setBlastRadius] = useState(1)
  const [enabled, setEnabled] = useState(true)
  const [faultTypes, setFaultTypes] = useState<{ id: number; name: string }[]>([])
  /** 已选目标（后端 `chaos_scenario_target` 行）。**编辑时必须原样回传**——接口是「整体替换」，
   *  缺 `targets` 等于把已配的目标全部删掉（曾因此在编辑场景后目标静默清空）。 */
  const [targets, setTargets] = useState<{ targetType: string; targetId: number; targetName?: string }[]>([])
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    if (!open) {
      return
    }
    http.get<{ id: number; name: string }[]>('/api/v1/chaos-fault-templates')
      .then((list) => setFaultTypes(list ?? []))
      .catch(() => setFaultTypes([]))
    if (!scenarioId) {
      setName('')
      setDescription('')
      setFaultType('')
      setTargetType('HOST')
      setTargetIds('')
      setInjectParams('{}')
      setSteadyState('')
      setBlastRadius(1)
      setEnabled(true)
      setTargets([])
      return
    }
    setBusy(true)
    http.get<any>(`/api/v1/chaos-scenarios/${scenarioId}`)
      .then((detail) => {
        setName(detail.name ?? '')
        setDescription(detail.description ?? '')
        setFaultType(detail.faultType ?? '')
        setTargetType(detail.targetType ?? 'HOST')
        setTargetIds(Array.isArray(detail.targetIds) ? detail.targetIds.join(',') : detail.targetIds ?? '')
        setInjectParams(detail.injectParams ?? '{}')
        setSteadyState(detail.steadyState ?? '')
        setBlastRadius(detail.blastRadius ?? 1)
        setEnabled(detail.enabled === 1 || detail.enabled === true)
        setTargets(Array.isArray(detail.targets) ? detail.targets : [])
      })
      .catch((cause: Error) => showError(cause))
      .finally(() => setBusy(false))
  }, [scenarioId, open, http])

  async function submit() {
    if (!name.trim()) {
      message.warning('请填写场景名称')
      return
    }
    if (!faultType.trim()) {
      message.warning('请选择故障类型')
      return
    }
    if (!steadyState.trim()) {
      message.warning('请填写稳态假设')
      return
    }
    try {
      JSON.parse(injectParams || '{}')
    } catch {
      message.warning('注入参数必须是合法 JSON')
      return
    }
    try {
      JSON.parse(steadyState)
    } catch {
      message.warning('稳态假设必须是合法 JSON')
      return
    }
    setBusy(true)
    try {
      const body = {
        name: name.trim(),
        description: description || null,
        faultType: faultType.trim(),
        targetType,
        targetIds: targetIds.trim() || null,
        injectParams: injectParams.trim() || '{}',
        steadyState: steadyState.trim(),
        blastRadius,
        enabled,
        // 整体替换：带上已配目标，否则后端会当「改成了没有目标」而清空
        targets: targets.map((t) => ({
          targetType: t.targetType ?? targetType,
          targetId: t.targetId,
          targetName: t.targetName,
        })),
      }
      if (scenarioId) {
        await http.put(`/api/v1/chaos-scenarios/${scenarioId}`, body)
      } else {
        await http.post('/api/v1/chaos-scenarios', body)
      }
      message.success('已保存场景')
      onSaved()
      onClose()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  return (
    <Modal
      title={<span>{scenarioId ? '编辑场景' : '新建场景'}</span>}
      open={open}
      onCancel={onClose}
      width={860}
      destroyOnHidden
      confirmLoading={busy}
      okText={scenarioId ? '保存' : '创建场景'}
      cancelText="取消"
      okButtonProps={{ disabled: !canManage }}
      onOk={() => void submit()}
    >
      <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
        <Space orientation="horizontal" style={{ width: '100%' }} size={12}>
          <span style={{ flex: 1 }}>
            <Typography.Text>场景名称</Typography.Text>
            <Input style={{ marginTop: 4 }} value={name} placeholder="如 注入 CPU 负载"
              onChange={(event) => setName(event.target.value)} />
          </span>
          <span style={{ flex: 1 }}>
            <Typography.Text>故障类型</Typography.Text>
            <Select style={{ width: '100%' }} value={faultType} disabled={!canManage}
              options={faultTypes.map((item) => ({ value: item.name, label: item.name }))}
              onChange={(value: string) => setFaultType(value)} />
          </span>
        </Space>
        <Space orientation="horizontal" style={{ width: '100%' }} size={12}>
          <span style={{ flex: 1 }}>
            <Typography.Text>目标类型</Typography.Text>
            <Select style={{ width: '100%' }} value={targetType} disabled={!canManage}
              options={[
                { value: 'HOST', label: '主机' },
                { value: 'INSTANCE', label: '实例' },
                { value: 'SERVICE', label: '服务' },
                { value: 'NAMESPACE', label: '命名空间' },
              ]}
              onChange={(value: string) => setTargetType(value)} />
          </span>
          <span style={{ flex: 1 }}>
            <Typography.Text>目标 ID（逗号分隔）</Typography.Text>
            <Input style={{ marginTop: 4 }} value={targetIds} placeholder="如 101,102,103"
              onChange={(event) => setTargetIds(event.target.value)} />
          </span>
        </Space>
        <Space orientation="horizontal" style={{ width: '100%' }} size={12}>
          <span style={{ flex: 1 }}>
            <Typography.Text>注入参数（JSON）</Typography.Text>
            <Input.TextArea style={{ marginTop: 4 }} rows={3} value={injectParams}
              onChange={(event) => setInjectParams(event.target.value)} />
          </span>
          <span style={{ flex: 1 }}>
            <Typography.Text>稳态假设（JSON）</Typography.Text>
            <Input.TextArea style={{ marginTop: 4 }} rows={3} value={steadyState}
              placeholder='{"http": {"url": "...", "expectStatus": 200}}'
              onChange={(event) => setSteadyState(event.target.value)} />
          </span>
        </Space>
        <Space orientation="horizontal" style={{ width: '100%' }} size={12}>
          <span style={{ flex: 1 }}>
            <Typography.Text>爆炸半径</Typography.Text>
            <InputNumber style={{ marginTop: 4 }} min={1} value={blastRadius}
              onChange={(value) => setBlastRadius(value ?? 1)} />
          </span>
          <span style={{ flex: 1 }}>
            <Typography.Text>启用</Typography.Text>
            <Switch style={{ marginTop: 24 }} checked={enabled}
              onChange={(checked) => setEnabled(checked)} />
          </span>
        </Space>
        <Typography.Text type="secondary" style={{ fontSize: 12, marginTop: 8 }}>
          提示：场景只做「定义」，不真注入。故障类型须先在「故障模板」页登记；稳态假设用于判定演练结论。
        </Typography.Text>
      </Space>
    </Modal>
  )
}
