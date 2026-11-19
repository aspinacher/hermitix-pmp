import { useCallback, useEffect, useState } from 'react'
import { Button, Card, Input, Modal, Popconfirm, Select, Space, Switch, Table, Tag, Typography, message } from 'antd'
import { DeleteOutlined, EditOutlined, PlusOutlined } from '@ant-design/icons'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 混沌演练 → **故障模板库**（`/chaos/fault-templates`，S-147 P1）：故障类型 ->
 * 注入参数 schema + 默认稳态假设。数据化，内置 ChaosBlade 常见项，可追加。
 *
 * <p>演练场景新建时，故障类型须从这里选；平台不自研注入器，只做模板台账。</p>
 */
interface Template {
  id: number
  faultType?: string
  faultName?: string
  paramSchema?: any
  defaultSteadyState?: any
  description?: string
  enabled?: number
  createTime?: string
  updateTime?: string
}

export default function ChaosFaultTemplates({ http, hasPermission }: PluginPageProps) {
  const [rows, setRows] = useState<Template[]>([])
  const [loading, setLoading] = useState(false)
  const [editorOpen, setEditorOpen] = useState(false)
  const [editingId, setEditingId] = useState<number | undefined>(undefined)

  const canManage = hasPermission('chaos:manage')
  // T-3 第三批：批量删除选中集（同用例双域模式）
  const [selectedIds, setSelectedIds] = useState<number[]>([])

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<Template[]>('/api/v1/chaos-fault-templates')) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  async function remove(t: Template) {
    try {
      await http.del(`/api/v1/chaos-fault-templates/${t.id}`)
      message.success('模板已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** T-3 批量删除：逐条删（无批量端点），allSettled 兜底——部分失败也如实报数 */
  async function batchRemove() {
    const results = await Promise.allSettled(selectedIds.map((id) => http.del(`/api/v1/chaos-fault-templates/${id}`)))
    const ok = results.filter((r) => r.status === 'fulfilled').length
    const fail = results.length - ok
    message.success(`已删除 ${ok} 个模板${fail > 0 ? `，失败 ${fail} 个` : ''}`)
    setSelectedIds([])
    await load()
  }

  const columns: DataTableColumn<Template>[] = [
    {
      title: '故障类型', dataIndex: 'faultType', width: 140,
      render: (value: string, row) => (
        <Space orientation="vertical" size={0}>
          <Typography.Text strong>{value}</Typography.Text>
          {row.faultName
            ? <Typography.Text type="secondary" style={{ fontSize: 12 }}>{row.faultName}</Typography.Text>
            : null}
        </Space>
      ),
    },
    {
      title: '参数 schema', dataIndex: 'paramSchema', width: 220,
      render: (value?: any) => <Typography.Text type="secondary" style={{ fontSize: 12 }}>
        {typeof value === 'string' ? value : JSON.stringify(value || {})}
      </Typography.Text>,
    },
    {
      title: '默认稳态假设', dataIndex: 'defaultSteadyState', width: 220,
      render: (value?: any) => <Typography.Text type="secondary" style={{ fontSize: 12 }}>
        {typeof value === 'string' ? value : JSON.stringify(value || {})}
      </Typography.Text>,
    },
    {
      title: '描述', dataIndex: 'description', width: 160,
      render: (value?: string) => value || '—',
    },
    {
      title: '启用', dataIndex: 'enabled', width: 90,
      render: (value?: number) => <Tag color={value === 1 ? 'green' : 'default'}>{value === 1 ? '启用' : '禁用'}</Tag>,
    },
    {
      title: '操作', key: 'actions', width: 150, fixed: 'right' as const, resizable: false, alwaysShow: true,
      render: (_: unknown, row: Template) => (
        <Space size={4}>
          <Button type="link" icon={<EditOutlined />}
            onClick={() => { setEditingId(row.id); setEditorOpen(true) }}>
            {canManage ? '编辑' : '查看'}
          </Button>
          {canManage && (
            <Popconfirm title="删除该模板？" onConfirm={() => void remove(row)}>
              <Button type="link" danger>删除</Button>
            </Popconfirm>
          )}
        </Space>
      ),
    },
  ]

  return (
    <Card
      title={<PageTitle text="故障模板" topic="chaos.faultTemplates" />}
      extra={canManage && (
        <Space size={8}>
          {selectedIds.length > 0 && (
            <Popconfirm title={`确认删除选中的 ${selectedIds.length} 个模板？`} onConfirm={() => void batchRemove()}>
              <Button danger>批量删除（{selectedIds.length}）</Button>
            </Popconfirm>
          )}
          <Button type="primary" icon={<PlusOutlined />}
            onClick={() => { setEditingId(undefined); setEditorOpen(true) }}>新建模板</Button>
        </Space>
      )}
    >
      <DataTable<Template>
        tableKey="chaos.faultTemplates"
        user={{ hasPermission } as any}
        rowKey="id"
        rowSelection={{ selectedRowKeys: selectedIds, onChange: (keys) => setSelectedIds(keys as number[]) }}
        size="small"
        loading={loading}
        dataSource={rows}
        columns={columns}
        search={{ placeholder: '搜索故障类型 / 名称', localFields: ['faultType', 'faultName', 'description'] }}
        pagination={{ pageSize: 20, showSizeChanger: false, showTotal: (total) => `共 ${total} 条` }}
      />
      <ChaosFaultTemplateEditor
        http={http}
        open={editorOpen}
        canManage={canManage}
        templateId={editingId}
        onClose={() => setEditorOpen(false)}
        onSaved={() => void load()}
      />
    </Card>
  )
}

/**
 * 故障模板编辑器（弹窗）：新建 / 编辑一个故障模板。
 */
export function ChaosFaultTemplateEditor({ http, open, canManage, templateId, onClose, onSaved }: Props) {
  const [faultType, setFaultType] = useState('')
  const [faultName, setFaultName] = useState('')
  const [paramSchema, setParamSchema] = useState('{}')
  const [defaultSteadyState, setDefaultSteadyState] = useState('{}')
  const [description, setDescription] = useState('')
  const [enabled, setEnabled] = useState(true)
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    if (!open) {
      return
    }
    if (!templateId) {
      setFaultType('')
      setFaultName('')
      setParamSchema('{}')
      setDefaultSteadyState('{}')
      setDescription('')
      setEnabled(true)
      return
    }
    setBusy(true)
    http.get<any>(`/api/v1/chaos-fault-templates/${templateId}`)
      .then((detail) => {
        setFaultType(detail.faultType ?? '')
        setFaultName(detail.faultName ?? '')
        setParamSchema(detail.paramSchema ?? '{}')
        setDefaultSteadyState(detail.defaultSteadyState ?? '{}')
        setDescription(detail.description ?? '')
        setEnabled(detail.enabled === 1 || detail.enabled === true)
      })
      .catch((cause: Error) => showError(cause))
      .finally(() => setBusy(false))
  }, [templateId, open, http])

  async function submit() {
    if (!faultType.trim()) {
      message.warning('请填写故障类型')
      return
    }
    if (!faultName.trim()) {
      message.warning('请填写故障名称')
      return
    }
    try {
      JSON.parse(paramSchema || '{}')
    } catch {
      message.warning('参数 schema 必须是合法 JSON')
      return
    }
    try {
      JSON.parse(defaultSteadyState || '{}')
    } catch {
      message.warning('默认稳态假设必须是合法 JSON')
      return
    }
    setBusy(true)
    try {
      const body = {
        faultType: faultType.trim(),
        faultName: faultName.trim(),
        paramSchema: paramSchema.trim() || '{}',
        defaultSteadyState: defaultSteadyState.trim() || '{}',
        description: description || null,
        enabled,
      }
      if (templateId) {
        await http.put(`/api/v1/chaos-fault-templates/${templateId}`, body)
      } else {
        await http.post('/api/v1/chaos-fault-templates', body)
      }
      message.success(templateId ? '已保存模板' : '已创建模板')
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
      title={<span>{templateId ? '编辑模板' : '新建模板'}</span>}
      open={open}
      onCancel={onClose}
      width={900}
      destroyOnHidden
      confirmLoading={busy}
      okText={templateId ? '保存' : '创建模板'}
      cancelText="取消"
      okButtonProps={{ disabled: !canManage }}
      onOk={() => void submit()}
    >
      <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
        <Space orientation="horizontal" style={{ width: '100%' }} size={12}>
          <span style={{ flex: 1 }}>
            <Typography.Text>故障类型</Typography.Text>
            <Input style={{ marginTop: 4 }} value={faultType} placeholder="如 CPU 占用"
              onChange={(event) => setFaultType(event.target.value)} />
          </span>
          <span style={{ flex: 1 }}>
            <Typography.Text>故障名称</Typography.Text>
            <Input style={{ marginTop: 4 }} value={faultName} placeholder="如 注入 CPU 满载"
              onChange={(event) => setFaultName(event.target.value)} />
          </span>
        </Space>
        <Space orientation="horizontal" style={{ width: '100%' }} size={12}>
          <span style={{ flex: 1 }}>
            <Typography.Text>参数 schema（JSON）</Typography.Text>
            <Input.TextArea style={{ marginTop: 4 }} rows={3} value={paramSchema}
              placeholder='{"duration": "number", "cpu": "number"}'
              onChange={(event) => setParamSchema(event.target.value)} />
          </span>
          <span style={{ flex: 1 }}>
            <Typography.Text>默认稳态假设（JSON）</Typography.Text>
            <Input.TextArea style={{ marginTop: 4 }} rows={3} value={defaultSteadyState}
              placeholder='{"http": {"url": "...", "expectStatus": 200}}'
              onChange={(event) => setDefaultSteadyState(event.target.value)} />
          </span>
        </Space>
        <Space orientation="horizontal" style={{ width: '100%' }} size={12}>
          <span style={{ flex: 1 }}>
            <Typography.Text>描述</Typography.Text>
            <Input style={{ marginTop: 4 }} value={description}
              onChange={(event) => setDescription(event.target.value)} />
          </span>
          <span style={{ flex: 1 }}>
            <Typography.Text>启用</Typography.Text>
            <Switch style={{ marginTop: 24 }} checked={enabled}
              onChange={(checked) => setEnabled(checked)} />
          </span>
        </Space>
      </Space>
    </Modal>
  )
}

interface Props {
  http: PluginPageProps['http']
  open: boolean
  canManage: boolean
  templateId?: number
  onClose(): void
  onSaved(): void
}
