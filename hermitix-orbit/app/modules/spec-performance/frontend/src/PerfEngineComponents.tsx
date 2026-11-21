import { useCallback, useEffect, useMemo, useState } from 'react'
import {
  Button, Card, Form, Input, Modal, Popconfirm, Select, Space, Switch, Table, Tag, Typography, message,
} from 'antd'
import { DeleteOutlined, EditOutlined, PlusOutlined } from '@ant-design/icons'
import { PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { CAPABILITY_OPTIONS } from './PerfEngineCatalog'

/**
 * 性能测试 › **引擎管理 › 组件与角色**页签（S-273-P1，33 册 §二）。
 *
 * <p><b>它管什么</b>：一个引擎的**组件模板清单**——引擎由多个组件组成、组件承担不同角色
 * （controller / agent / collector…），组件间的 `requires` 依赖是**拓扑边**：P2 部署方案推导
 * 按它排序（先 controller 后 agent…）。本页只做**声明与维护**，不做拖拽关系图（后续批）。</p>
 *
 * <p><b>归属两级</b>：「平台共享」组件（`engine_code=''`）所有引擎共用，改写需平台管理员
 * （后端 403 拦截）；引擎自有组件只属于所选引擎。列表是「所选引擎 ∪ 平台共享」合并视图，
 * 每行标出归属——照调研项注册表（S-109）的合并口径。</p>
 *
 * <p><b>增改删同一接口</b>：PUT `/api/v1/perf-engines/components` 幂等 upsert
 * （(engine_code, role_code) 覆盖，无则建、有则改）；删除走同一接口的 `deleted` 标记（软删）。</p>
 */

/** 组件行（与后端 spec-performance.engineComponent.list 的列对齐）。 */
interface ComponentRow {
  id?: number
  /** '' = 平台共享（所有引擎共用） */
  engineCode: string
  roleCode: string
  roleName: string
  isExecution: number
  deployKind: string
  requires?: string
  packRefs?: string
  defaultsJson?: string
  capabilities?: string
}

/** 引擎清单里的一项（scope 选择用）。 */
interface EngineMeta {
  id: number
  code: string
  name: string
}

/** 部署形态（33 册 §二 三值，与后端 EngineComponentSave.DEPLOY_KINDS 一致）。 */
const DEPLOY_KIND_OPTIONS = [
  { value: 'process', label: '进程（目标机直装）' },
  { value: 'container', label: '容器' },
  { value: 'service', label: '外部服务' },
]

const DEPLOY_KIND_COLORS: Record<string, string> = {
  process: 'blue',
  container: 'cyan',
  service: 'gold',
}

/** 逗号串 → 标签数组（去空）。 */
function tagsOf(value?: string): string[] {
  return value ? value.split(',').map((item) => item.trim()).filter(Boolean) : []
}

export default function PerfEngineComponents({ http, hasPermission }: PluginPageProps) {
  /** 所看引擎（'' = 平台共享）。默认取引擎清单第一个（通常 jmeter，按 sort_order）。 */
  const [scope, setScope] = useState('')
  const [engines, setEngines] = useState<EngineMeta[]>([])
  const [rows, setRows] = useState<ComponentRow[]>([])
  const [loading, setLoading] = useState(false)
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<ComponentRow | null>(null)
  const [form] = Form.useForm()

  const canManage = hasPermission('engine:manage:platform')

  const loadEngines = useCallback(async () => {
    try {
      const list = (await http.get<EngineMeta[]>('/api/v1/perf-engines/catalog')) ?? []
      setEngines(list)
      setScope((prev) => prev || (list[0]?.code ?? ''))
    } catch (cause) {
      showError(cause)
    }
  }, [http])

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<ComponentRow[]>('/api/v1/perf-engines/components', { engineCode: scope })) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http, scope])

  useEffect(() => { void loadEngines() }, [loadEngines])
  useEffect(() => { void load() }, [load])

  /** 新增：清空表单并打开弹窗（归属＝当前 scope）。 */
  function create() {
    setEditing(null)
    form.resetFields()
    form.setFieldsValue({ deployKind: 'process', isExecution: false })
    setOpen(true)
  }

  /** 编辑：回填并打开弹窗（**roleCode 不给改**——它是组件的稳定键，归属也不漂移）。 */
  function edit(row: ComponentRow) {
    setEditing(row)
    form.setFieldsValue({
      roleCode: row.roleCode,
      roleName: row.roleName,
      isExecution: row.isExecution === 1,
      deployKind: row.deployKind,
      requires: tagsOf(row.requires),
      packRefs: tagsOf(row.packRefs),
      defaultsJson: row.defaultsJson,
      capabilities: tagsOf(row.capabilities),
    })
    setOpen(true)
  }

  /** 保存（新增与编辑同一口，按 editing 分）。 */
  async function save() {
    const values = await form.validateFields()
    const scopeCode = editing ? editing.engineCode : scope
    try {
      await http.put('/api/v1/perf-engines/components', {
        engineCode: scopeCode,
        components: [{
          engineCode: scopeCode,
          roleCode: (values.roleCode as string).trim(),
          roleName: values.roleName,
          isExecution: values.isExecution ? 1 : 0,
          deployKind: values.deployKind,
          requires: (values.requires as string[] | undefined)?.join(',') ?? '',
          packRefs: (values.packRefs as string[] | undefined)?.join(',') ?? '',
          defaultsJson: values.defaultsJson ?? '',
          capabilities: (values.capabilities as string[] | undefined)?.join(',') ?? '',
        }],
      })
      message.success(`组件「${values.roleName}」已保存`)
      setOpen(false)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 删除＝同一接口的 deleted 标记（软删——历史部署方案可能还引用着它）。 */
  async function remove(row: ComponentRow) {
    try {
      await http.put('/api/v1/perf-engines/components', {
        engineCode: row.engineCode,
        components: [{ engineCode: row.engineCode, roleCode: row.roleCode, deleted: true }],
      })
      message.success(`组件「${row.roleName}」已删除`)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 依赖角色的候选项＝合并视图里的其它角色（与后端对账口径一致）。 */
  const roleOptions = useMemo(
    () => rows
      .filter((row) => !(editing && row.engineCode === editing.engineCode && row.roleCode === editing.roleCode))
      .map((row) => ({
        value: row.roleCode,
        label: row.roleCode === row.roleName ? row.roleCode : `${row.roleCode}（${row.roleName}）`,
      })),
    [rows, editing],
  )

  /** scope 的展示名。 */
  const scopeName = useMemo(() => {
    const map = new Map<string, string>([['', '平台共享']])
    engines.forEach((item) => map.set(item.code, item.name))
    return (code: string) => map.get(code) ?? code
  }, [engines])

  return (
    <Card
      title={<PageTitle text="组件与角色" topic="perf.engineComponents" />}
      extra={(
        <Space>
          <Select
            value={scope}
            onChange={setScope}
            options={[
              { value: '', label: '平台共享（全部引擎）' },
              ...engines.map((item) => ({ value: item.code, label: item.name })),
            ]}
            style={{ width: 190 }}
            aria-label="选择引擎"
          />
          {canManage && (
            <Button type="primary" icon={<PlusOutlined />} onClick={create}>新增组件</Button>
          )}
        </Space>
      )}
    >
      <Table<ComponentRow>
        size="small"
        rowKey={(row) => `${row.engineCode}|${row.roleCode}`}
        loading={loading}
        dataSource={rows}
        pagination={false}
        columns={[
          {
            title: '角色', dataIndex: 'roleCode', width: 200,
            render: (value: string, row: ComponentRow) => (
              <Space size={4}>
                <Typography.Text strong>{value}</Typography.Text>
                {row.isExecution === 1 && <Tag color="orange">执行</Tag>}
                {row.engineCode === '' && <Tag color="purple">平台共享</Tag>}
              </Space>
            ),
          },
          { title: '角色名', dataIndex: 'roleName', width: 150 },
          {
            title: '部署形态', dataIndex: 'deployKind', width: 150,
            render: (value: string) => (
              <Tag color={DEPLOY_KIND_COLORS[value] ?? 'default'}>
                {DEPLOY_KIND_OPTIONS.find((item) => item.value === value)?.label ?? value}
              </Tag>
            ),
          },
          {
            title: '依赖角色', dataIndex: 'requires', ellipsis: true, minWidth: 150,
            render: (value?: string) => {
              const tags = tagsOf(value)
              return tags.length > 0
                ? tags.map((tag) => <Tag key={tag}>{tag}</Tag>)
                : <Typography.Text type="secondary">—</Typography.Text>
            },
          },
          {
            title: '所需制品', dataIndex: 'packRefs', ellipsis: true, minWidth: 150,
            render: (value?: string) => {
              const tags = tagsOf(value)
              return tags.length > 0
                ? tags.map((tag) => <Tag key={tag} color="geekblue">{tag}</Tag>)
                : <Typography.Text type="secondary">—</Typography.Text>
            },
          },
          {
            title: '能力', dataIndex: 'capabilities', ellipsis: true, minWidth: 140,
            render: (value?: string) => {
              const tags = tagsOf(value)
              return tags.length > 0
                ? tags.map((tag) => (
                  <Tag key={tag}>{CAPABILITY_OPTIONS.find((item) => item.value === tag)?.label ?? tag}</Tag>
                ))
                : <Typography.Text type="secondary">—</Typography.Text>
            },
          },
          {
            title: '操作', key: 'actions', width: 130, fixed: 'right' as const,
            render: (_: unknown, row: ComponentRow) => (
              <Space size={4}>
                {canManage && (
                  <Button type="link" icon={<EditOutlined />} onClick={() => edit(row)}>编辑</Button>
                )}
                {canManage && (
                  <Popconfirm
                    title={`删除组件 ${row.roleName}？`}
                    description="软删：历史部署方案若引用过它，记录仍可追溯。"
                    onConfirm={() => void remove(row)}
                  >
                    <Button type="link" danger icon={<DeleteOutlined />}>删除</Button>
                  </Popconfirm>
                )}
              </Space>
            ),
          },
        ]}
      />
      <Typography.Paragraph type="secondary" style={{ marginTop: 12, marginBottom: 0 }}>
        **组件角色**是引擎的组成声明（33 册 §二）：`requires` 依赖关系在 P2 用于部署方案推导
        （先 controller 后 agent…）；**平台共享**组件所有引擎可见，改写需平台管理员。
        **执行角色**标记＝测试单元默认挂接的角色（**每引擎恰一个**，未标记时默认 agent——评审落定；
        多处标记会被后端拒绝）。
      </Typography.Paragraph>

      <Modal
        title={editing
          ? `编辑组件 · ${editing.roleName}${editing.engineCode === '' ? '（平台共享）' : `（${scopeName(editing.engineCode)}）`}`
          : `新增组件 · ${scopeName(scope)}`}
        open={open}
        onCancel={() => setOpen(false)}
        onOk={() => void save()}
        okText="保存"
        cancelText="取消"
        destroyOnClose
      >
        <Form form={form} layout="vertical">
          <Form.Item name="roleCode" label="角色码"
            rules={[
              { required: true, message: '请输入角色码' },
              { pattern: /^[a-z0-9][a-z0-9_-]{0,63}$/, message: '小写字母 / 数字 / 下划线 / 连字符' },
            ]}
            extra={editing ? '角色码是稳定键，编辑时不给改' : '如 controller、agent、collector'}>
            <Input id="engine-component-role-code" disabled={!!editing}
              placeholder="小写字母 / 数字 / 下划线 / 连字符" />
          </Form.Item>
          <Form.Item name="roleName" label="角色名" rules={[{ required: true, message: '请输入角色名' }]}>
            <Input id="engine-component-role-name" placeholder="如 控制器、执行器（界面用语）" />
          </Form.Item>
          <Space size={10} wrap>
            <Form.Item name="deployKind" label="部署形态"
              extra="决定 P2 部署方案怎么装它：目标机进程 / 容器 / 外部服务">
              <Select id="engine-component-deploy-kind" style={{ width: 190 }} options={DEPLOY_KIND_OPTIONS} />
            </Form.Item>
            <Form.Item name="isExecution" label="执行角色" valuePropName="checked"
              extra="勾上＝测试单元默认挂这个角色；每引擎只能有一个（评审落定）">
              <Switch id="engine-component-is-execution" />
            </Form.Item>
          </Space>
          <Form.Item name="requires" label="依赖角色"
            extra="这条组件要先等谁起来（逗号分隔多选）；P2 按它排部署顺序">
            <Select id="engine-component-requires" mode="tags" allowClear placeholder="选依赖的其它角色"
              options={roleOptions} />
          </Form.Item>
          <Form.Item name="packRefs" label="所需制品（安装包版本）"
            extra="这个角色要装哪些包（如 apache-jmeter-5.6.3）；可自由填，安装包见「安装包」页签">
            <Select id="engine-component-pack-refs" mode="tags" allowClear
              placeholder="填安装包版本名，回车分隔" />
          </Form.Item>
          <Form.Item name="capabilities" label="能力"
            extra="该角色支持的高级配置块（S-108 口径，同引擎清单的能力码）">
            <Select id="engine-component-capabilities" mode="multiple" allowClear
              placeholder="选支持的高级配置块" options={CAPABILITY_OPTIONS} />
          </Form.Item>
          <Form.Item name="defaultsJson" label="默认参数（JSON）"
            extra="端口 / 端口映射 / 内存 / 启动参数模板，如 {&quot;port&quot;: 1099}">
            <Input.TextArea id="engine-component-defaults" rows={3}
              placeholder='{"port": 1099}' />
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  )
}
