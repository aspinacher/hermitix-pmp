import { useCallback, useEffect, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { Button, Card, Form, Input, Modal, Popconfirm, Select, Space, Switch, Tag, Typography, message } from 'antd'
import { PlusOutlined } from '@ant-design/icons'
import { ConceptHint, DataTable, PageTitle, showError, fetchAll } from '@hermitix-orbit/plugin-ui'
import { deviceTypeColumns, isLocalExec, paramFields, type DeviceType } from './DeviceTypesTab'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import { useUsagesGuard, type EntityUsage } from './UsagesModal'
import ProbeDeviceModal, { probeCodeForAccess } from './ProbeDeviceModal'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 设备资源（S-189 落地 S-186 方案：`/ops/devices`）：**设备资源池 / 设备 / 设备类型**三页签。
 *
 * <p>把原来散在三处的同义词收成一套（见 `08_设计文档/25_资源池与部署环境.md`）：</p>
 * <ul>
 *   <li>**设备类型**——一台设备是什么、怎么接入（数据化：内置 + 自定义）。原 `ops_node.kind`
 *       只有 LOCAL/REMOTE 两个硬编码值，加不了「容器集群」；</li>
 *   <li>**设备**——一台可寻址的目标（`ops_node`，别名「机器」，带 `deviceType`/`deviceParams`）；</li>
 *   <li>**设备资源池**——一组设备（`ops_pool`，各域只引用 `pool_id`，不再各建一套）。</li>
 * </ul>
 *
 * <p>本页只做**管理**：部署仍是 ops 编排的一条命令（模板是数据），加「集群部署」＝加一条动作行。
 * 设计见 `docs/09_决策记录/2026-11-03-S-186设备资源池设计.md`。</p>
 */
type DeviceTab = 'pools' | 'devices' | 'types'


/** 设备（`ops_node`）：一台可寻址的目标。 */
interface Device {
  id: number
  name: string
  /** 指 ops_device_type.name */
  deviceType: string
  /** 接入参数（JSON，字段由类型的 paramSchema 声明） */
  deviceParams?: string
  /** **是否本机同步执行**（由设备类型的 local_exec 决定，后端联表带出） */
  localExec?: number
  address?: string
  tags?: string
  description?: string
  status: string
  lastSeen?: string
  /** 由 node.list 联表带出：接入方式（**由设备类型决定**；可自定义）与用途标识 */
  access?: string
  domain?: string
}

/** 设备资源池（`ops_pool`）：一组设备。 */
interface DevicePool {
  id: number
  name: string
  form: string
  domains?: string
  scope?: string
  projectId?: number
  workType?: string
  description?: string
  nodeIds?: number[]
}

/**
 * 接入方式的**建议值**（S-227）。
 *
 * <p><b>不是白名单</b>：接入方式由设备类型自己声明，**用户可以自定义**——
 * 下拉给的是「常见值 + 允许自由输入」，不是「只能选这几个」。
 * 此前这里是写死的五个值，且「本机同步」靠另一个写死的 {@code LOCAL_ACCESSES} 判定，
 * 用户加一种接入方式后平台不认。</p>
 */
const ACCESS_SUGGEST = [
  { value: 'LOCAL', label: 'LOCAL —— 本机同步执行（平台容器自身）' },
  { value: 'AGENT', label: 'AGENT —— agent PULL 通道' },
  { value: 'SSH', label: 'SSH —— 远程登录' },
  { value: 'DOCKER', label: 'DOCKER —— docker 端点' },
  { value: 'K8S', label: 'K8S —— 容器集群端点' },
]

const FORMS = [
  { value: 'CONTAINER', label: '容器（docker run）' },
  { value: 'VM', label: '虚拟机（进程式）' },
  { value: 'NONE', label: '只登记（不部署）' },
]

/**
 * 这个设备类型是不是「本机同步执行」（S-227）。
 *
 * <p>判据＝**类型自己声明的 `local_exec`**，不是接入方式的名字——
 * 接入方式可自定义（MY_LOCAL / ANSIBLE / …），只有类型勾了「本机同步执行」才在本机起子进程。</p>
 */

const DOMAIN_SUGGEST = ['PERF', 'MOCK', 'MIDDLEWARE']

const formLabel = (value: string) =>
  value === 'CONTAINER' ? '容器' : value === 'VM' ? '虚拟机' : value === 'NONE' ? '只登记' : value
const formColor = (value: string) =>
  value === 'CONTAINER' ? 'geekblue' : value === 'VM' ? 'purple' : 'default'


export default function OpsDevices(props: PluginPageProps) {
  const { http, hasPermission, user } = props
  const canManage = hasPermission('ops:action')

  /**
   * 初始页签：**URL 的 `?tab=` 优先**，否则「设备」。
   *
   * <p>为什么要有 `?tab=`：运维中心的菜单里「资源池管理」与「设备资源」是**两个入口**，
   * 但设备资源池的界面就在本页的**第一个页签**里（设备资源池 / 设备 / 设备类型 三页签，
   * S-189 落的）。菜单点「资源池管理」要直接落在池那一页，否则用户点进去看到的是
   * 「设备」——**入口与内容对不上**，等于没修。
   *
   * <p>用 `useSearchParams`（react-router-dom）而非手读 `window.location.search`：
   * 前者跟着路由变化重渲染（SPA 内跳转不会丢），后者只在首次挂载时取一次。</p>
   */
  const [searchParams] = useSearchParams()
  const initialTab = ((): DeviceTab => {
    const wanted = searchParams.get('tab')
    return wanted === 'pools' || wanted === 'types' ? wanted : 'devices'
  })()

  const [tab, setTab] = useState<DeviceTab>(initialTab)
  const [types, setTypes] = useState<DeviceType[]>([])
  const [devices, setDevices] = useState<Device[]>([])
  const [pools, setPools] = useState<DevicePool[]>([])
  const [projects, setProjects] = useState<{ id: number; name: string; slug: string }[]>([])
  const [loading, setLoading] = useState(false)
  // 正在探测的设备（S-186 第 5 步：探测动作数据行已有，这里是触发入口）
  const [probing, setProbing] = useState<Device | null>(null)

  const [open, setOpen] = useState(false)
  const [saving, setSaving] = useState(false)
  const [editing, setEditing] = useState<DeviceType | Device | DevicePool | null>(null)
  const [form] = Form.useForm()
  // 类型变了要跟着换接入参数表单 → 该类型的模板（两处联动都靠这一个值）
  const editingTypeName = Form.useWatch<string>('deviceType', form)
  const poolScope = Form.useWatch<string>('scope', form)
  // 池 / 设备行的「在用 / 删除」联动（S-234 P6 设备侧 + P7 其余）：先查在用再决定摆明细还是弹确认——
  // 状态机收在 UsagesModal 里，两套只是端点、种类标签与解绑提示不同
  const poolUsages = useUsagesGuard(http, {
    fetchUsages: (id) => http.get<EntityUsage[]>(`/api/v1/ops/pools/${id}/usages`),
    onDelete: (id) => void remove(id),
    kindLabels: { PERF_SCENARIO: '压测场景（场景绑定）', MOCK_INSTANCE: '挡板实例（挂池）' },
    unbindHint: '压测场景在「场景设计」的执行配置里换池；挡板实例在编辑表单里换池',
  })
  const deviceUsages = useUsagesGuard(http, {
    fetchUsages: (id) => http.get<EntityUsage[]>(`/api/v1/ops/nodes/${id}/usages`),
    onDelete: (id) => void remove(id),
    kindLabels: { POOL_MEMBER: '资源池（池成员）', MOCK_INSTANCE: '挡板实例（部署目标）' },
    unbindHint: '在「设备资源池」把它移出池成员；挡板实例改部署目标',
  })

  const load = useCallback(async () => {
    setLoading(true)
    try {
      // 运维中心列表接口回**裸数组**（非 {list,total}）——照实取（S-99 的教训）
      const [typeRows, deviceRows, poolRows, projRows] = await Promise.all([
        http.get<DeviceType[]>('/api/v1/ops/device-types').catch(() => []),
        http.get<Device[]>('/api/v1/ops/nodes').catch(() => []),
        http.get<DevicePool[]>('/api/v1/ops/pools').catch(() => []),
        // 项目下拉要**全部**：经 fetchAll 逐页取（服务端每页钳到 100，直接发大 pageSize 会静默丢）
        fetchAll<{ id: number; name: string; slug: string }>(http, '/api/v1/projects').catch(() => []),
      ])
      setTypes(typeRows ?? [])
      setDevices(deviceRows ?? [])
      setPools(poolRows ?? [])
      setProjects(projRows ?? [])
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  const typeName = useCallback((id: number) => types.find((t) => t.id === id)?.name, [types])
  const deviceName = useCallback((id: number) => devices.find((d) => d.id === id)?.name, [devices])

  // ───────────────── 弹窗开关 ─────────────────

  function openDeviceCreate() {
    form.resetFields()
    form.setFieldsValue({ deviceType: types[0]?.name ?? '', deviceParams: {}, status: 'UNKNOWN' })
    setEditing(null)
    setOpen(true)
  }
  function openDeviceEdit(row: Device) {
    form.resetFields()
    let params: Record<string, string> = {}
    try {
      const parsed = JSON.parse(row.deviceParams ?? '{}') as unknown
      if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
        params = parsed as Record<string, string>
      }
    } catch {
      params = {}
    }
    form.setFieldsValue({ ...row, deviceParams: params })
    setEditing(row)
    setOpen(true)
  }
  function openTypeCreate() {
    form.resetFields()
    form.setFieldsValue({ access: 'AGENT', paramSchema: '{}' })
    setEditing(null)
    setOpen(true)
  }
  function openTypeEdit(row: DeviceType) {
    form.resetFields()
    form.setFieldsValue({
      ...row,
      // 后端存 0/1，表单用 boolean（S-227：localExec 是「类型自己声明的本机同步执行」标志）
      localExec: isLocalExec(row),
      paramSchema: row.paramSchema && row.paramSchema !== 'null' ? row.paramSchema : '{}',
    })
    setEditing(row)
    setOpen(true)
  }
  function openPoolCreate() {
    form.resetFields()
    form.setFieldsValue({ form: 'VM', domains: [], scope: 'PLATFORM', nodeIds: [] })
    setEditing(null)
    setOpen(true)
  }
  function openPoolEdit(row: DevicePool) {
    form.resetFields()
    form.setFieldsValue({
      ...row,
      domains: (row.domains ?? '').split(',').map((item) => item.trim()).filter(Boolean),
      nodeIds: row.nodeIds ?? [],
    })
    setEditing(row)
    setOpen(true)
  }

  async function submit(values: Record<string, unknown>) {
    setSaving(true)
    try {
      if (tab === 'devices') {
        // `deviceParams` 在 DB 里是 **JSON 文本列**，而表单的嵌套路径给的是对象——
        // 直接发对象会让后端拿到 "{端口=22}"（Java 的 Map.toString）而不是合法 JSON。故在此序列化。
        const raw = values.deviceParams
        const deviceParams = raw && typeof raw === 'object' && !Array.isArray(raw)
          ? JSON.stringify(raw)
          : (typeof raw === 'string' ? raw : '{}')
        const payload = { ...values, deviceParams }
        if (editing) {
          await http.put(`/api/v1/ops/nodes/${editing.id}`, payload)
        } else {
          await http.post('/api/v1/ops/nodes', payload)
        }
      } else if (tab === 'types') {
        // 表单的 `localExec` 是 boolean（Switch），后端存 0/1 ⇒ 在此转（S-227）
        const payload = { ...values, localExec: values.localExec ? 1 : 0 }
        if (editing) {
          await http.put(`/api/v1/ops/device-types/${editing.id}`, payload)
        } else {
          await http.post('/api/v1/ops/device-types', payload)
        }
      } else {
        const payload = { ...values, nodeIds: values.nodeIds ?? [] }
        if (editing) {
          await http.put(`/api/v1/ops/pools/${editing.id}`, payload)
        } else {
          await http.post('/api/v1/ops/pools', payload)
        }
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

  async function remove(id: number) {
    const path = tab === 'devices' ? '/api/v1/ops/nodes'
      : tab === 'types' ? '/api/v1/ops/device-types' : '/api/v1/ops/pools'
    try {
      await http.del(`${path}/${id}`)
      message.success('已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  // ───────────────── 列表列 ─────────────────


  const deviceColumns: DataTableColumn<Device>[] = [
    { title: '名称', dataIndex: 'name', sortable: true, minWidth: 160 },
    {
      title: '类型', dataIndex: 'deviceType', width: 120,
      render: (v: string) => <Tag color="blue">{v}</Tag>,
    },
    {
      title: '接入', dataIndex: 'access', width: 100,
      // 判据＝设备**类型**声明的 localExec（后端联表带出）——不是接入方式的名字
      render: (v: string | undefined, row: Device) => {
        const local = isLocalExec(row)
        return (
          <Tag color={local ? 'blue' : 'default'}>
            {local ? '本机同步' : '远程通道'}
          </Tag>
        )
      },
    },
    {
      title: '状态', dataIndex: 'status', width: 90,
      render: (status: string) => (
        <Tag color={status === 'ONLINE' ? 'success' : status === 'OFFLINE' ? 'red' : 'default'}>{status}</Tag>
      ),
    },
    { title: '地址', dataIndex: 'address', width: 150, render: (v?: string) => v || '—' },
    { title: '标签', dataIndex: 'tags', width: 140, render: (v?: string) => v || '—' },
    { title: '最近心跳', dataIndex: 'lastSeen', width: 160, render: (v?: string) => v || '—' },
    ...(canManage ? [{
      title: '操作', key: 'actions', width: 200, fixed: 'right' as const, alwaysShow: true, resizable: false,
      render: (_: unknown, row: Device) => (
        <Space size={4}>
          {probeCodeForAccess(row.access) ? <Button type="link" onClick={() => setProbing(row)}>探测</Button> : null}
          <Button type="link" onClick={() => void deviceUsages.inspect(row)}>在用</Button>
          <Button type="link" onClick={() => openDeviceEdit(row)}>编辑</Button>
          <Popconfirm title="删除该设备？" description="被池成员关系 / 挡板实例引用时后端会拒绝"
            {...deviceUsages.confirmProps(row)}>
            <Button type="link" danger onClick={() => void deviceUsages.prepareDelete(row)}>删除</Button>
          </Popconfirm>
        </Space>
      ),
    }] : []),
  ]

  const poolColumns: DataTableColumn<DevicePool>[] = [
    { title: '池名', dataIndex: 'name', sortable: true, minWidth: 160 },
    {
      title: '作用域', dataIndex: 'scope', width: 170,
      render: (value: string, row: DevicePool) => {
        const scope = value || 'PLATFORM'
        const projectName = projects.find((p) => p.id === row.projectId)?.name ?? `#${row.projectId}`
        if (scope === 'PLATFORM') {
          return <Tag color="green">平台级</Tag>
        }
        return scope === 'PROJECT'
          ? <Tag color="gold">项目：{projectName}</Tag>
          : <Tag color="volcano">类型：{projectName} · {row.workType}</Tag>
      },
    },
    {
      title: '可见域', dataIndex: 'domains', width: 150,
      render: (value?: string) => {
        const list = (value ?? '').split(',').map((item) => item.trim()).filter(Boolean)
        return list.length
          ? <Space size={4} wrap>{list.map((item) => <Tag key={item} color="blue">{item}</Tag>)}</Space>
          : <Typography.Text type="secondary">通用</Typography.Text>
      },
    },
    {
      title: '部署形态', dataIndex: 'form', width: 110,
      render: (value: string) => <Tag color={formColor(value)}>{formLabel(value)}</Tag>,
    },
    {
      title: '设备', key: 'members', width: 280,
      render: (_: unknown, row: DevicePool) => (row.nodeIds?.length
        ? <Space size={4} wrap>{row.nodeIds.map((id) => <Tag key={id}>{deviceName(id) ?? `#${id}`}</Tag>)}</Space>
        : <Typography.Text type="secondary">空池（先加设备）</Typography.Text>),
    },
    { title: '说明', dataIndex: 'description', render: (v?: string) => v || '—' },
    ...(canManage ? [{
      title: '操作', key: 'actions', width: 170, fixed: 'right' as const, alwaysShow: true, resizable: false,
      render: (_: unknown, row: DevicePool) => (
        <Space size={4}>
          <Button type="link" onClick={() => void poolUsages.inspect(row)}>在用</Button>
          <Button type="link" onClick={() => openPoolEdit(row)}>编辑</Button>
          <Popconfirm title="删除该资源池？" description="成员关系随删解除；被场景绑定 / 挡板实例挂池时后端会拒绝"
            {...poolUsages.confirmProps(row)}>
            <Button type="link" danger onClick={() => void poolUsages.prepareDelete(row)}>删除</Button>
          </Popconfirm>
        </Space>
      ),
    }] : []),
  ]

  const createButton = () => {
    if (!canManage) {
      return null
    }
    if (tab === 'devices') {
      return <Button type="primary" icon={<PlusOutlined />} onClick={openDeviceCreate}>新建设备</Button>
    }
    if (tab === 'types') {
      return <Button type="primary" icon={<PlusOutlined />} onClick={openTypeCreate}>新建设备类型</Button>
    }
    return <Button type="primary" icon={<PlusOutlined />} onClick={openPoolCreate}>新建资源池</Button>
  }

  // 选中的设备类型 → 它的接入参数模板（设备表单按它渲染输入框）
  const selectedType = types.find((t) => t.name === editingTypeName)
  const typeParamFields = paramFields(selectedType?.paramSchema)

  return (
    <>
      <PageTitle text="设备资源">
        <ConceptHint text="设备类型决定一台设备是什么、怎么接入；设备是一台可寻址的目标；资源池是一组设备，各域只引用不复制。" />
      </PageTitle>
      <Card
        tabList={[
          { key: 'devices', tab: `设备（${devices.length}）` },
          { key: 'pools', tab: `设备资源池（${pools.length}）` },
          { key: 'types', tab: `设备类型（${types.length}）` },
        ]}
        activeTabKey={tab}
        onTabChange={(key) => setTab(key as DeviceTab)}
        tabBarExtraContent={createButton()}
      >
        {tab === 'devices' && (
          <DataTable
            tableKey="ops.devices"
            user={user}
            rowKey="id"
            dataSource={devices}
            columns={deviceColumns}
            loading={loading}
            pagination={false}
            search={{ placeholder: '搜索设备名 / 标签', localFields: ['name', 'tags'] }}
          />
        )}
        {tab === 'pools' && (
          <DataTable
            tableKey="ops.pools"
            user={user}
            rowKey="id"
            dataSource={pools}
            columns={poolColumns}
            loading={loading}
            pagination={false}
            search={{ placeholder: '搜索池名', localFields: ['name'] }}
          />
        )}
        {tab === 'types' && (
          <DataTable
            tableKey="ops.deviceTypes"
            user={user}
            rowKey="id"
            dataSource={types}
            columns={deviceTypeColumns(devices, canManage, openTypeEdit, (id) => void remove(id))}
            loading={loading}
            pagination={false}
            search={{ placeholder: '搜索类型名 / 用途', localFields: ['name', 'domain'] }}
          />
        )}
      </Card>

      <Modal
        title={
          tab === 'types'
            ? `${editing ? '编辑设备类型' : '新建设备类型'}${editing && tab === 'types' ? '：' + editing.name : ''}`
            : tab === 'devices'
              ? (editing ? '编辑设备' : '新建设备')
              : (editing ? '编辑资源池' : '新建资源池')
        }
        open={open}
        onCancel={() => setOpen(false)}
        confirmLoading={saving}
        onOk={() => form.submit()}
        width={680}
        destroyOnHidden
      >
        <Form form={form} layout="vertical" onFinish={submit}>
          {tab === 'types' && (
            <>
              <Form.Item name="name" label="类型名" rules={[{ required: true, message: '请输入类型名' }]}>
                <Input id="device-type-name" placeholder="如 容器集群 / 数据库 / 交换机" />
              </Form.Item>
              <Space size={12} wrap>
                <Form.Item name="domain" label="用途标识"
                  tooltip="PERF / MOCK / MIDDLEWARE…——资源池的「可见域」用同一套词表">
                  <Input id="device-type-domain" style={{ width: 200 }} placeholder="如 MIDDLEWARE" />
                </Form.Item>
                <Form.Item name="access" label="接入方式" rules={[{ required: true, message: '请选择接入方式' }]}
                  tooltip="**可自定义**（下拉给的是常见值，也能直接输入）——如 ANSIBLE / NOMAD。决定「命令怎么送到这台机器」">
                  <Select id="device-type-access" style={{ width: 260 }}
                    options={ACCESS_SUGGEST}
                    showSearch
                    // **允许自由输入**：接入方式不该被写死的几个值限住（S-227）
                    mode="tags" maxTagCount={1} />
                </Form.Item>
                <Form.Item name="localExec" label="本机同步执行" valuePropName="checked"
                  tooltip="**这个类型是否在平台本机起子进程同步跑**。不勾 ⇒ 走 agent 的 PULL 通道。">
                  <Switch id="device-type-local-exec" />
                </Form.Item>
              </Space>
              <Form.Item name="paramSchema" label="接入参数模板"
                tooltip="JSON 对象：{字段名: 说明}。设备新增时按它渲染输入框（键名不对会保存失败）">
                <Input.TextArea id="device-type-params" rows={3} placeholder='{"公网地址":"集群 API 地址，含端口"}' />
              </Form.Item>
              <Form.Item name="description" label="说明">
                <Input.TextArea id="device-type-desc" rows={2} placeholder="这类设备代表什么、怎么接入" />
              </Form.Item>
            </>
          )}

          {tab === 'devices' && (
            <>
              <Form.Item name="name" label="设备名" rules={[{ required: true, message: '请输入设备名' }]}>
                <Input id="device-name" placeholder="执行机按同名认领身份，改名会失联" />
              </Form.Item>
              <Form.Item name="deviceType" label="设备类型" rules={[{ required: true, message: '请选设备类型' }]}
                tooltip="必须是已登记的类型——接入方式由它决定">
                <Select id="device-device-type" style={{ width: 280 }} showSearch optionFilterProp="label"
                  placeholder="选类型" options={types.map((t) => ({ value: t.name, label: `${t.name}（${t.access ?? '?'}）` }))} />
              </Form.Item>
              {typeParamFields.map((field) => (
                <Form.Item key={field.name} name={['deviceParams', field.name]} label={field.name}
                  tooltip={field.hint || '该类型的接入参数'}
                  rules={[{ required: false }]}>
                  <Input id={`device-param-${field.name}`} placeholder={field.hint || field.name} />
                </Form.Item>
              ))}
              <Form.Item name="address" label="地址">
                <Input id="device-address" placeholder="http://10.0.0.2:8080（可留空）" />
              </Form.Item>
              <Form.Item name="tags" label="标签"
                extra="逗号分隔。编排里按标签选一批目标，取代原来的「机器组」">
                <Input id="device-tags" placeholder="web,cn-north" />
              </Form.Item>
              <Form.Item name="description" label="说明">
                <Input.TextArea id="device-desc" rows={2} />
              </Form.Item>
            </>
          )}

          {tab === 'pools' && (
            <>
              <Form.Item name="name" label="池名" rules={[{ required: true, message: '请输入池名' }]}>
                <Input id="pool-name" placeholder="如 压测执行机池 / 挡板容器环境池" />
              </Form.Item>
              <Form.Item name="scope" label="作用域" initialValue="PLATFORM"
                tooltip="平台级＝全平台共享；项目级＝某项目私有；类型级＝某项目某工作类型私有">
                <Select id="pool-scope" style={{ width: 220 }} options={[
                  { value: 'PLATFORM', label: '平台级（共享）' },
                  { value: 'PROJECT', label: '项目级（私有）' },
                  { value: 'TYPE', label: '类型级（项目 × 类型）' },
                ]} />
              </Form.Item>
              {poolScope && poolScope !== 'PLATFORM' && (
                <Form.Item name="projectId" label="归属项目" rules={[{ required: true, message: '请选择项目' }]}>
                  <Select id="pool-project" showSearch optionFilterProp="label" style={{ width: 280 }}
                    placeholder="选项目" options={projects.map((p) => ({ value: p.id, label: `${p.name}（${p.slug}）` }))} />
                </Form.Item>
              )}
              {poolScope === 'TYPE' && (
                <Form.Item name="workType" label="归属工作类型" rules={[{ required: true, message: '请填工作类型' }]}>
                  <Input id="pool-worktype" style={{ width: 220 }} placeholder="如 performance" />
                </Form.Item>
              )}
              <Space size={10} wrap>
                <Form.Item name="domains" label="可见域" tooltip="哪几类用途能看到这个池；留空＝通用（对任何域可见）">
                  <Select id="pool-domains" mode="tags" style={{ width: 280 }} allowClear
                    placeholder="留空＝通用" options={DOMAIN_SUGGEST.map((d) => ({ value: d, label: d }))} />
                </Form.Item>
                <Form.Item name="form" label="部署形态" initialValue="VM">
                  <Select id="pool-form" style={{ width: 200 }} options={FORMS} />
                </Form.Item>
              </Space>
              <Form.Item name="nodeIds" label="成员设备">
                <Select id="pool-nodes" mode="multiple" allowClear placeholder="选设备"
                  options={devices.map((d) => ({
                    value: d.id,
                    label: `${d.name}（${d.deviceType}${d.status ? ' · ' + d.status : ''}）`,
                  }))} />
              </Form.Item>
              <Form.Item name="description" label="说明">
                <Input.TextArea id="pool-desc" rows={2} placeholder="这组设备给哪类用途" />
              </Form.Item>
            </>
          )}
        </Form>
      </Modal>
      {poolUsages.modal}
      {deviceUsages.modal}
      <ProbeDeviceModal http={http} open={probing !== null} device={probing} devices={devices} onClose={() => setProbing(null)} />
    </>
  )
}
