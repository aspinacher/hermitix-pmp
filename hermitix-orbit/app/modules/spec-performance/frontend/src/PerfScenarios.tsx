import { useCallback, useEffect, useState } from 'react'
import { Button, Card, Form, Input, Modal, Popconfirm, Select, Space, Tag, Typography, message } from 'antd'
import { PlusOutlined } from '@ant-design/icons'
import { DataTable, MarkdownEditor, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PageData, PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 性能测试 → **脚本设计**（列表页，对齐 MeterSphere）。
 *
 * <p>工具栏（搜索 + 列设置由共享 {@link DataTable} 提供）在上，「新建脚本」是页面动作留在
 * Card extra，下面是脚本行式列表：名称（点进脚本编辑页）/ 引擎 / 创建人 / 更新时间 / 操作。
 * 脚本的编辑、调试、执行都在**独立的脚本编辑页**（`/perf/scenario/:id`）里做——
 * 这里是 MeterSphere 的「测试」列表，不承载任何压力参数（压力参数属于脚本内的测试单元）。
 * 执行过的记录在「测试记录」（`/perf/records`）里看。</p>
 *
 * <p><b>测试策略</b>已移到「测试编排」（S-138）：本页只管脚本本身，不再有策略列 / 策略字段——
 * 策略是「一次编排」的属性（基准 / 负载 / 容量…），不是单个脚本的。</p>
 *
 * <p><b>S-154</b>：本页**去掉「状态 / 测试记录」两列**——记录归属**编排**（`perf_execution.plan_run_id`），
 * 不再是脚本的属性。脚本列表只看「有哪些脚本」，执行情况去「测试记录」按编排看。</p>
 */
interface Scenario {
  id: number
  name: string
  description?: string
  creator?: string
  updateTime?: string
  /** 压测引擎（S-64）：引擎 id（jmeter/k6/…/自定义）——清单数据化于 perf.engines */
  engine?: string
}

export default function PerfScenarios({ http, hasPermission, navigate, user }: PluginPageProps) {
  // 脚本编辑是**独立整页**（S-141：子页已移到顶栏，不再是页签里的子页）
  const openDesign = (id: number) => navigate(`/perf/scenario/${id}`)
  const [rows, setRows] = useState<Scenario[]>([])
  /** S-155：勾选的行（批量删除用） */
  const [selected, setSelected] = useState<number[]>([])
  const [total, setTotal] = useState(0)
  const [pageNum, setPageNum] = useState(1)
  const [keyword, setKeyword] = useState('')
  const [loading, setLoading] = useState(false)
  const [open, setOpen] = useState(false)
  const [saving, setSaving] = useState(false)
  /** 压测引擎清单（S-64，数据驱动，可自定义）：值＝引擎 id、显示名 */
  const [engines, setEngines] = useState<{ id: string; name: string }[]>([])
  const [form] = Form.useForm()

  const canCreate = hasPermission('scenario:create')
  const canEdit = hasPermission('scenario:edit')
  const canDelete = hasPermission('scenario:delete')
  const canManage = hasPermission('scenario:manage')

  // 压测引擎清单（S-64）：下拉候选项，数据化于 `perf.engines`（可加自定义引擎）
  useEffect(() => {
    http.get<{ engines?: { id: string; name: string }[] }>('/api/v1/perf-settings')
      .then((settings) => setEngines(settings?.engines ?? []))
      .catch(() => setEngines([]))
  }, [http])

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const page = await http.get<PageData<Scenario>>('/api/v1/scenarios', {
        pageNum, pageSize: 20, keyword: keyword || undefined,
      })
      setRows(page.list ?? [])
      setTotal(page.total ?? 0)
    } finally {
      setLoading(false)
    }
  }, [http, pageNum, keyword])

  useEffect(() => { void load() }, [load])

  /**
   * **批量删除**（S-155）：逐条走**既有单删**（脚本＝软删 + 改名 tombstone，S-149），
   * 最后**汇总成功 / 失败**（不静默吞错）。
   */
  async function bulkRemove() {
    if (selected.length === 0) {
      return
    }
    const results = await Promise.allSettled(selected.map((id) => http.del(`/api/v1/scenarios/${id}`)))
    const failed = results.filter((result) => result.status === 'rejected').length
    if (failed > 0) {
      message.warning(`已删除 ${selected.length - failed} 条，${failed} 条失败`)
    } else {
      message.success(`已删除 ${selected.length} 条`)
    }
    setSelected([])
    await load()
  }

  /** 新建：先填名称/描述落一条脚本，再进编辑页配置脚本与压力（与 MeterSphere 一致） */
  async function create(values: Record<string, unknown>) {
    setSaving(true)
    try {
      const created = await http.post<{ id: number }>('/api/v1/scenarios', values)
      message.success('脚本已创建')
      setOpen(false)
      form.resetFields()
      openDesign(created.id)
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  async function remove(scenario: Scenario) {
    try {
      await http.del(`/api/v1/scenarios/${scenario.id}`)
      message.success('脚本已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 复制脚本（S-102）：把源脚本的脚本 + 配置整体拷成新脚本 */
  async function duplicate(scenario: Scenario) {
    try {
      await http.post(`/api/v1/scenarios/${scenario.id}/duplicate`, {})
      message.success('已复制脚本')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 列定义：每列显式宽度（不允许挤在一起），数字列右对齐，空值由 DataTable 统一兜「—」 */
  const columns: DataTableColumn<Scenario>[] = [
    {
      title: '脚本名称', dataIndex: 'name', width: 260, sortable: true,
      render: (value: string, row) => (
        <Space orientation="vertical" size={0}>
          <Typography.Link onClick={() => openDesign(row.id)}>{value}</Typography.Link>
          {row.description
            ? <Typography.Text type="secondary" style={{ fontSize: 12 }}>{row.description}</Typography.Text>
            : null}
        </Space>
      ),
    },
    {
      // S-149：加**引擎**列——重名虽已禁，但同项目的脚本仍要一眼看出「这是哪个引擎的」
      title: '引擎', dataIndex: 'engine', width: 110, sortable: true,
      render: (value?: string) => (value
        ? <Tag>{engines.find((engine) => engine.id === value)?.name ?? value}</Tag>
        : <Typography.Text type="secondary">—</Typography.Text>),
    },
    {
      title: '创建人', dataIndex: 'creator', width: 110, sortable: true },
    { title: '更新时间', dataIndex: 'updateTime', width: 170, sortable: true },
    {
      title: '操作', key: 'actions', width: 150, fixed: 'right' as const,
      resizable: false, alwaysShow: true,
      render: (_: unknown, row: Scenario) => (
        <Space size={4}>
          <Button type="link" onClick={() => openDesign(row.id)}>
            {canEdit ? '编辑' : '查看'}
          </Button>
          {canManage && (
            <Button type="link" onClick={() => void duplicate(row)}>复制</Button>
          )}
          {canDelete && (
            <Popconfirm title="删除该场景？" onConfirm={() => void remove(row)}>
              <Button type="link" danger>删除</Button>
            </Popconfirm>
          )}
        </Space>
      ),
    },
  ]

  return (
    <Card
      title={<PageTitle text="脚本设计" topic="spec-performance.list" />}
      // 新建入口必须留在列表页：脚本编辑页（/perf/scenario/:id）与「脚本设计」Tab
      // **都要求已有脚本 id**，空列表时若没有这个按钮就建不出第一个脚本——
      // 曾经把它删掉（意图是「从脚本设计 Tab 进」），结果新项目直接卡死。
      extra={(
        <Space>
          {canDelete && selected.length > 0 && (
            <Popconfirm title={`删除所选 ${selected.length} 条？`} onConfirm={() => void bulkRemove()}>
              <Button danger>批量删除（{selected.length}）</Button>
            </Popconfirm>
          )}
          {canCreate && (
            <Button type="primary" icon={<PlusOutlined />} onClick={() => { form.resetFields(); setOpen(true) }}>
              新建脚本
            </Button>
          )}
        </Space>
      )}
    >
      <DataTable<Scenario>
        tableKey="perf.scenarios"
        user={user}
        rowKey="id"
        size="small"
        loading={loading}
        dataSource={rows}
        rowSelection={{
          selectedRowKeys: selected,
          onChange: (keys) => setSelected(keys as number[]),
        }}
        columns={columns}
        search={{
          placeholder: '搜索脚本名称 / 描述',
          // 后端分页页：搜索走服务端 keyword（DataTable 只递关键词，请求由本页发）
          onKeyword: (value) => { setPageNum(1); setKeyword(value) },
        }}
        pagination={{ current: pageNum, pageSize: 20, total, showSizeChanger: false, onChange: setPageNum }}
      />

      <Modal
        title="新建测试脚本"
        open={open}
        onCancel={() => setOpen(false)}
        confirmLoading={saving}
        okText="创建并配置"
        onOk={() => form.submit()}
        destroyOnHidden
      >
        <Form form={form} layout="vertical" onFinish={create}>
          <Form.Item name="name" label="脚本名称" rules={[{ required: true, message: '请输入脚本名称' }]}>
            <Input autoFocus placeholder="如 登录接口压测" />
          </Form.Item>
          {/* **不选引擎**（S-187）：引擎由上传脚本时**内容识别**得出，不该在建模时手选——
              手选会选错（选 k6 却传 jmx），且多一个与脚本内容无关的输入项。
              识别逻辑见 ScriptDetect.detect，识别不出时编辑页再提示。 */}
          <Form.Item name="description" label="描述" getValueFromEvent={(value: string) => value}>
            <MarkdownEditor />
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  )
}

