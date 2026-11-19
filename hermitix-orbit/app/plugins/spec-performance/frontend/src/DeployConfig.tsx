import { useCallback, useEffect, useMemo, useState } from 'react'
import { Button, Card, Form, Input, Modal, Popconfirm, Select, Space, Switch, Table, Tag, Typography, message } from 'antd'
import { DeleteOutlined, EditOutlined, PlusOutlined } from '@ant-design/icons'
import { PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { CAPABILITY_OPTIONS } from './PerfEngineCatalog'

/** 部署关系配置·统一页（S-273-P2，用户 2026-11-13 定向：挡板/制品/资源池关系配置与性能引擎同页同构）。
 *  域选择器（PERF/MOCK，开放词汇预留）→ 运行单元下拉 → 组件与角色区块（改造自
 *  PerfEngineComponents：engineCode 参数 → domain+unitCode）；制品/资源池绑定区块随余片。 */
interface ComponentRow {
  id?: number
  unitCode: string
  roleCode: string
  roleName: string
  isExecution: number
  deployKind: string
  requires?: string
  packRefs?: string
  defaultsJson?: string
  capabilities?: string
}

/** 域定义（开放词汇：新域在此追加即可，页面/路由零改动）。 */
const DOMAINS = [
  { code: 'PERF', label: '压测引擎', unitLabel: '引擎' },
  { code: 'MOCK', label: '挡板', unitLabel: '运行时' },
]

/** 部署形态（33 册 §二 三值）。 */
const DEPLOY_KIND_OPTIONS = [
  { value: 'process', label: '进程（目标机直装）' },
  { value: 'container', label: '容器' },
  { value: 'service', label: '外部服务' },
]

export default function DeployConfig({ http, hasPermission }: PluginPageProps) {
  const [domain, setDomain] = useState('PERF')
  const [units, setUnits] = useState<{ code: string; name: string }[]>([])
  const [unitCode, setUnitCode] = useState<string>('')
  const [rows, setRows] = useState<ComponentRow[]>([])
  const [packs, setPacks] = useState<{ id: number; version: string }[]>([])
  const [loading, setLoading] = useState(false)
  const [editOpen, setEditOpen] = useState(false)
  const [editing, setEditing] = useState<ComponentRow | null>(null)
  const [form] = Form.useForm()
  const canManage = hasPermission !== undefined ? hasPermission('engine:manage:platform') : true
  const domainDef = DOMAINS.find((d) => d.code === domain) ?? DOMAINS[0]

  // 单元清单按域拉取：PERF=引擎清单；MOCK=挡板运行时清单（接口已有）
  const loadUnits = useCallback(async (d: string) => {
    try {
      if (d === 'PERF') {
        const data = await http.get<{ list?: { code?: string; name?: string }[] }>('/api/v1/perf-engines/catalog')
        const list = (data as unknown as { list?: { code?: string; name?: string }[] }).list ?? []
        setUnits(list.filter((x) => x.code).map((x) => ({ code: String(x.code), name: String(x.name ?? x.code) })))
      } else {
        // MOCK：挡板运行时清单（对接既有接口；失败留空不炸页）
        try {
          const data = await http.get<{ list?: { code?: string; name?: string }[] }>('/api/v1/mock-runtimes')
          const list = (data as unknown as { list?: { code?: string; name?: string }[] }).list ?? []
          setUnits(list.filter((x) => x.code).map((x) => ({ code: String(x.code), name: String(x.name ?? x.code) })))
        } catch {
          setUnits([])
        }
      }
    } catch (e) {
      showError(e)
    }
  }, [http])

  // 组件清单（合并视图：本单元 ∪ 平台共享）
  // 制品包清单（pack_refs 勾选源；perf_engine_pack 列表）
  const loadPacks = useCallback(async () => {
    try {
      const data = await http.get<{ list?: { id: number; version?: string }[] }>('/api/v1/perf-engines')
      setPacks(((data as unknown as { list?: { id: number; version?: string }[] }).list ?? []).map((x) => ({ id: x.id, version: x.version ?? `#${x.id}` })))
    } catch {
      setPacks([])
    }
  }, [http])

  const loadComponents = useCallback(async (uc: string) => {
    if (!uc) { setRows([]); return }
    setLoading(true)
    try {
      const data = await http.get<{ components?: ComponentRow[] }>(`/api/v1/perf-engines/${uc}/components`)
      setRows((data as unknown as { components?: ComponentRow[] }).components ?? [])
    } catch (e) {
      showError(e)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void loadUnits(domain) }, [domain, loadUnits])
  useEffect(() => { void loadPacks() }, [loadPacks])
  useEffect(() => { void loadComponents(unitCode) }, [unitCode, loadComponents])
  useEffect(() => { setUnitCode('') }, [domain])

  const openEdit = (row: ComponentRow | null) => {
    setEditing(row ?? { unitCode, roleCode: '', roleName: '', isExecution: 0, deployKind: 'process', requires: '', packRefs: '', defaultsJson: '', capabilities: '' })
    const packIds = (() => {
      if (!row?.packRefs) return []
      try { return (JSON.parse(row.packRefs) as (number | string)[]).map(String) } catch { return [] }
    })()
    form.setFieldsValue(row ?? { roleCode: '', roleName: '', isExecution: false, deployKind: 'process', requires: '', packRefs: '', defaultsJson: '', capabilities: [] })
    if (row) form.setFieldValue('packRefs', packIds)
    setEditOpen(true)
  }

  const saveAll = async (list: ComponentRow[]) => {
    try {
      await http.put(`/api/v1/perf-engines/${unitCode}/components`, { components: list })
      message.success('已保存')
      await loadComponents(unitCode)
    } catch (e) {
      showError(e)
    }
  }

  const submitEdit = async () => {
    const values = await form.validateFields()
    const row: ComponentRow = {
      ...(editing ?? { unitCode }),
      unitCode,
      roleCode: values.roleCode,
      roleName: values.roleName ?? '',
      isExecution: values.isExecution ? 1 : 0,
      deployKind: values.deployKind,
      requires: values.requires ?? '',
      packRefs: JSON.stringify((values.packRefs ?? []).map(Number)),
      defaultsJson: values.defaultsJson ?? '',
      capabilities: Array.isArray(values.capabilities) ? values.capabilities.join(',') : (values.capabilities ?? ''),
    }
    // 单行 upsert：整片 = 现有行（替换/追加本行），删除标记不走这里（Popconfirm 直接发）
    const list = rows.filter((r) => r.roleCode !== row.roleCode).concat([{ ...row, unitCode }])
    await saveAll(list)
    setEditOpen(false)
  }

  const removeRow = async (row: ComponentRow) => {
    const list = rows.filter((r) => r.roleCode !== row.roleCode)
    await saveAll(list)
    message.success('已移除')
  }

  return (
    <Card title={<PageTitle text="部署关系配置" />}>
      <Space wrap style={{ marginBottom: 16 }}>
        <Typography.Text>域：</Typography.Text>
        <Select style={{ width: 180 }} value={domain}
          options={DOMAINS.map((d) => ({ value: d.code, label: d.label }))}
          onChange={(v) => setDomain(v)} />
        <Typography.Text>{domainDef.unitLabel}：</Typography.Text>
        <Select style={{ width: 260 }} placeholder={`选择${domainDef.unitLabel}`} value={unitCode || undefined}
          options={units.map((u) => ({ value: u.code, label: u.name }))}
          onChange={(v) => setUnitCode(v)} allowClear />
        {canManage && unitCode && (
          <Button type="primary" icon={<PlusOutlined />} onClick={() => openEdit(null)}>新增组件角色</Button>
        )}
      </Space>
      {!unitCode ? (
        <Typography.Text type="secondary">先选择{domainDef.unitLabel}，再配置其组件与角色</Typography.Text>
      ) : (
        <Table<ComponentRow>
          rowKey="roleCode"
          loading={loading}
          dataSource={rows}
          columns={[
            { title: '角色码', dataIndex: 'roleCode' },
            { title: '角色名', dataIndex: 'roleName' },
            { title: '执行角色', dataIndex: 'isExecution', render: (v: number) => (v === 1 ? <Tag color="green">是</Tag> : '') },
            { title: '部署形态', dataIndex: 'deployKind', render: (v: string) => (DEPLOY_KIND_OPTIONS.find((d) => d.value === v)?.label ?? v) },
            { title: '依赖', dataIndex: 'requires', render: (v: string) => (v ? v.split(',').map((t) => <Tag key={t}>{t}</Tag>) : '—') },
            { title: '操作', render: (_, r) => canManage ? (
              <Space>
                <Button size="small" type="link" icon={<EditOutlined />} onClick={() => openEdit(r)}>编辑</Button>
                <Popconfirm title={`移除角色 ${r.roleCode}？`} onConfirm={() => void removeRow(r)}>
                  <Button size="small" type="link" danger icon={<DeleteOutlined />}>移除</Button>
                </Popconfirm>
              </Space>
            ) : null },
          ]}
          pagination={false}
        />
      )}
      <Modal open={editOpen} title={editing?.roleCode ? `编辑角色 ${editing.roleCode}` : '新增组件角色'}
        onOk={() => void submitEdit()} onCancel={() => setEditOpen(false)} width={560}>
        <Form form={form} layout="vertical">
          <Form.Item name="roleCode" label="角色码" rules={[{ required: true, message: '必填' },
            { pattern: /^[a-z0-9][a-z0-9_-]{0,63}$/, message: '小写字母/数字/下划线/连字符' }]}
            extra={editing?.roleCode ? '角色码是稳定键，建后不改' : undefined}>
            <Input disabled={!!editing?.roleCode} />
          </Form.Item>
          <Form.Item name="roleName" label="角色显示名"><Input /></Form.Item>
          <Form.Item name="isExecution" label="执行角色" valuePropName="checked"
            extra="测试单元默认挂哪个角色（恰一个，评审 finding #2）">
            <Switch />
          </Form.Item>
          <Form.Item name="deployKind" label="部署形态">
            <Select options={DEPLOY_KIND_OPTIONS} />
          </Form.Item>
          <Form.Item name="requires" label="依赖角色码" extra="逗号分隔（如 controller）——拓扑边">
            <Input />
          </Form.Item>
          <Form.Item name="packRefs" label="制品绑定" extra="该角色所需安装包（勾选即绑定；保存时对账，缺件拒绝）">
            <Select mode="multiple" allowClear placeholder="勾选所需安装包"
              options={packs.map((pk) => ({ value: String(pk.id), label: pk.version }))} />
          </Form.Item>
          <Form.Item name="capabilities" label="能力码" extra="该角色支持的高级配置块（S-108 机制）">
            <Select mode="multiple" allowClear
              options={CAPABILITY_OPTIONS.map((c) => ({ value: c.value, label: c.label }))} />
          </Form.Item>
          <Form.Item name="defaultsJson" label="默认参数 JSON" extra="端口 / 端口映射 / 内存 / 启动参数模板">
            <Input.TextArea rows={3} placeholder='{ "port": 9270 }' />
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  )
}
