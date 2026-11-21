import { useCallback, useEffect, useMemo, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { Button, Card, Dropdown, Form, Input, Modal, Popconfirm, Select, Space, Tag, Tooltip, Typography, message } from 'antd'
import {
  CloudUploadOutlined, DeleteOutlined, DownloadOutlined, EditOutlined, MoreOutlined,
  PauseCircleOutlined, PlayCircleOutlined, PlusOutlined, SearchOutlined,
} from '@ant-design/icons'
import type { MenuProps } from 'antd'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn, PluginPageProps } from '@hermitix-orbit/plugin-ui'
import MockInstanceForm, { instancePayload } from './MockInstanceForm'
import type { MockInstanceRow } from './MockInstanceForm'
import { listRows, listTotal } from './listRows'
import { deployInstance, dispatchInstance, packAndDownload, stopInstance } from './mockOps'
import { mockRuntimes } from './mockRuntimes'
import type { MockInstanceLite } from './mockOps'

/**
 * **挡板管理**（列表页，S-225）——管**全部**挡板的索引。
 *
 * <p><b>为什么要有这一页</b>：此前挡板只有一个入口——IDE 里的**实例下拉**。
 * 挡板一多，那个下拉就是一条**没有搜索、不能按归属系统筛、不能排序**的长名单，
 * 而且**看不到全局**（有多少挡板、哪些在跑、哪些缺规则，都得逐个点开）。
 * 「挡板多的时候不好用」的**根**就是**缺一个能总览的入口**——
 * 把下拉换成 IDE 里的三栏左列，只是把同样的问题挪个位置。</p>
 *
 * <p><b>与 S-191 的关系</b>：S-191 定「IDE 是唯一的挡板页面、旧工作台已删」——
 * 本页**不是**复活旧工作台（旧工作台的问题是「三个平行页签、同一件事选两遍」），
 * 而是「**一个列表 → 点进去一个 IDE**」，**一条路、没有重复选择」。</p>
 */
interface MockRow {
  id: number
  name: string
  systemCode?: string
  httpPort: number
  nodeId?: number
  status?: string
  ruleCount?: number
  lastDispatchTime?: string
  lastPackTime?: string
  description?: string
  deployForm?: string
  /** 运行时实现（S-234 P3）：指 `mock_runtime.code`；空 = 内置默认。 */
  runtimeCode?: string
  external?: number
  workDir?: string
  deployArtifactId?: number
  poolId?: number
}

/** 状态徽标的配色（运行中 / 已停止 / 未知）。 */
const STATUS_COLOR: Record<string, string> = {
  RUNNING: 'green',
  STOPPED: 'default',
  UNKNOWN: 'orange',
}

/** 状态的中文名。 */
const STATUS_LABEL: Record<string, string> = {
  RUNNING: '运行中',
  STOPPED: '已停止',
  UNKNOWN: '未知',
}

export default function MockList({ http, hasPermission }: PluginPageProps) {
  const navigate = useNavigate()
  const [rows, setRows] = useState<MockRow[]>([])
  const [total, setTotal] = useState(0)
  const [loading, setLoading] = useState(false)
  const [keyword, setKeyword] = useState('')
  const [status, setStatus] = useState<string>('')
  const [pageNum, setPageNum] = useState(1)
  const [pageSize, setPageSize] = useState(20)
  /** 机器名（按 id 对上——插件间不互读表，前端用运维中心的节点清单对上） */
  const [nodes, setNodes] = useState<{ id: number; name?: string }[]>([])
  /** 编辑 / 新建挡板 */
  const [formOpen, setFormOpen] = useState(false)
  const [editing, setEditing] = useState<MockRow | null>(null)
  const [saving, setSaving] = useState(false)
  const [busyId, setBusyId] = useState<number | null>(null)
  /** 实例表单（由调用方持有——`MockInstanceForm` 要 `form.submit()` / `resetFields()`） */
  const [form] = Form.useForm()

  const canManage = hasPermission('mock:manage')
  // T-3 第八批：批量删除选中集（同前七批模式）
  const [selectedIds, setSelectedIds] = useState<number[]>([])

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const data = await http.get<unknown>('/api/v1/mock-instances', {
        pageNum,
        pageSize,
        ...(keyword ? { keyword } : {}),
        ...(status ? { status } : {}),
      })
      setRows(listRows<MockRow>(data))
      setTotal(listTotal(data))
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http, pageNum, pageSize, keyword, status])

  useEffect(() => { void load() }, [load])

  // 机器名：跨插件不互读表（插件解耦），用运维中心的节点清单在前端对上
  useEffect(() => {
    http.get<{ id: number; name?: string }[]>('/api/v1/ops/resources/machines')
      .then((list) => setNodes(list ?? []))
      .catch(() => setNodes([]))
  }, [http])

  const nodeName = useMemo(() => {
    const map = new Map<number, string>()
    nodes.forEach((node) => {
      if (node?.id) {
        map.set(node.id, node.name ?? `#${node.id}`)
      }
    })
    return (id?: number) => (id ? map.get(id) ?? `#${id}` : '—')
  }, [nodes])

  async function save(values: Record<string, unknown>) {
    setSaving(true)
    try {
      const payload = instancePayload(values)
      if (editing) {
        await http.put(`/api/v1/mock-instances/${editing.id}`, payload)
      } else {
        await http.post('/api/v1/mock-instances', payload)
      }
      setFormOpen(false)
      setEditing(null)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  async function remove(row: MockRow) {
    try {
      await http.del(`/api/v1/mock-instances/${row.id}`)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** T-3 批量删除：逐条删，allSettled 兜底——实例挂池/挂引用时后端拒删（在用保护），部分失败如实报数 */
  async function batchRemove() {
    const results = await Promise.allSettled(selectedIds.map((id) => http.del(`/api/v1/mock-instances/${id}`)))
    const ok = results.filter((r) => r.status === 'fulfilled').length
    const fail = results.length - ok
    message.success(`已删除 ${ok} 个挡板${fail > 0 ? `，失败 ${fail} 个（多为在用保护）` : ''}`)
    setSelectedIds([])
    await load()
  }

  /** 行内动作：部署 / 停止 / 下发（不必进 IDE——常用动作在列表上直接做）。 */
  async function act(row: MockRow, action: 'deploy' | 'stop' | 'dispatch') {
    setBusyId(row.id)
    try {
      const instance: MockInstanceLite = {
        id: row.id,
        name: row.name,
        nodeId: row.nodeId,
        httpPort: row.httpPort,
        workDir: row.workDir,
        deployArtifactId: row.deployArtifactId,
        deployForm: row.deployForm,
        poolId: row.poolId,
        external: row.external ?? 0,
        status: row.status ?? 'UNKNOWN',
      }
      if (action === 'deploy') {
        // **镜像取自运行时清单**（S-234 P3）
        const image = await mockRuntimes.containerImage(http, instance.runtimeCode)
        await deployInstance(http, instance, image)
      } else if (action === 'stop') {
        await stopInstance(http, instance)
      } else {
        await dispatchInstance(http, instance)
      }
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusyId(null)
    }
  }

  /**
   * 行内「更多」菜单的动作（**按用户心智命名**，S-236）。
   *
   * <p><b>命名口径</b>：此前是「部署 / 停止 / 下发」——那是**后端编排动作的名字**，
   * 用户看到并不知��在干什么。用户心里想的是三件事：
   * 「这个挡板现在跑着没有」（启动 / 停止）、「改了交易要不要生效」（生效到目标机）、
   * 「把交易规则拿出去」（导出交易组）。故按这三件事命名。</p>
   */
  async function onRowMenu(key: string, row: MockRow) {
    if (key === 'edit') {
      setEditing(row)
      form.resetFields()
      form.setFieldsValue({ ...row, external: !!row.external })
      setFormOpen(true)
      return
    }
    if (key === 'delete') {
      await remove(row)
      return
    }
    const instance: MockInstanceLite = {
      id: row.id,
      name: row.name,
      nodeId: row.nodeId,
      httpPort: row.httpPort,
      workDir: row.workDir,
      deployArtifactId: row.deployArtifactId,
      deployForm: row.deployForm,
      poolId: row.poolId,
      external: row.external ?? 0,
      status: row.status ?? 'UNKNOWN',
    }
    if (key === 'export') {
      // **导出交易组**：本机生成 zip 并下载（不碰目标机）
      await packAndDownload(http, instance)
      return
    }
    if (key === 'start') { await act(row, 'deploy'); return }
    if (key === 'stop') { await act(row, 'stop'); return }
    if (key === 'dispatch') { await act(row, 'dispatch') }
  }

  const columns: DataTableColumn<MockRow>[] = [
    {
      title: '名称', dataIndex: 'name', minWidth: 180,
      render: (value: string, row: MockRow) => (
        <a onClick={() => navigate(`/mock/ide/${row.id}`)}>{value}</a>
      ),
    },
    {
      title: '归属系统', dataIndex: 'systemCode', width: 120,
      render: (value?: string) => (value ? <Tag color="blue">{value}</Tag> : '—'),
    },
    {
      // **机器与端口合成一列**（S-236）：此前「机器」「端口」各占一列，
      // 加上其它列**总宽超过 1140px** ⇒ 默认布局横向溢出屏幕。
      // 这两样是「装在哪」的细节，合成一列（主机器 + 端口）更紧凑，也更好读。
      title: '部署位置', key: 'where', width: 190,
      render: (_: unknown, row: MockRow) => (
        <Space size={4}>
          <Typography.Text style={{ fontSize: 12 }}>{nodeName(row.nodeId)}</Typography.Text>
          <Tag style={{ marginInlineEnd: 0 }}>{row.httpPort}</Tag>
        </Space>
      ),
    },
    {
      // **运行时实现**（S-234 P3）：这个挡板用哪种实现跑——此前「实现」是代码里的隐含概念，
      // 用户看不见；现在它是数据，**看得见才知道自己在用哪一种**。
      title: '运行时', dataIndex: 'runtimeCode', width: 110,
      render: (value?: string) => (
        <Tag color="blue">{value || 'disguiser'}</Tag>
      ),
    },
    {
      title: '状态', dataIndex: 'status', width: 96,
      render: (value?: string) => (
        <Tag color={STATUS_COLOR[value ?? 'UNKNOWN']}>{STATUS_LABEL[value ?? 'UNKNOWN'] ?? value}</Tag>
      ),
    },
    {
      title: '交易数', dataIndex: 'ruleCount', width: 90, sortable: true,
      render: (value?: number) => (
        <Tooltip title={value ? '点「编辑交易」进去改' : '这个挡板还没有交易 —— 还没有对外提供任何接口'}>
          <Tag color={value ? 'default' : 'warning'}>{value ?? 0}</Tag>
        </Tooltip>
      ),
    },
    {
      title: '最后生效', dataIndex: 'lastDispatchTime', width: 150,
      render: (value?: string) => (value ? formatTime(value) : '从未生效'),
    },
    { title: '说明', dataIndex: 'description', ellipsis: true, minWidth: 120 },
    {
      // **操作列只留一个「更多」下拉**（S-236）：此前是**六个文字按钮**挤在 220px 固定列里
      // ⇒ 横向溢出屏幕，且常用的「编辑交易」被埋在中间。
      // 现在：常用动作（进 IDE 编辑交易）留在行内，其余收进下拉——列表是「总览」，
      // 不是「所有操作都摆出来」。
      title: '操作', key: 'actions', width: 130, fixed: 'right' as const, alwaysShow: true,
      render: (_: unknown, row: MockRow) => (
        <Space size={2}>
          <Button type="link" size="small" onClick={() => navigate(`/mock/ide/${row.id}`)}>编辑交易</Button>
          <Dropdown
            trigger={['click']}
            menu={{
              items: [
                ...(canManage ? ([
                  { key: 'edit', icon: <EditOutlined />, label: '编辑挡板配置' },
                  { key: 'start', icon: <PlayCircleOutlined />, label: '启动', disabled: row.external === 1 },
                  { key: 'stop', icon: <PauseCircleOutlined />, label: '停止', disabled: row.external === 1 },
                  { key: 'dispatch', icon: <CloudUploadOutlined />, label: '生效到目标机', disabled: row.external === 1 },
                ] as NonNullable<MenuProps['items']>) : []),
                { key: 'export', icon: <DownloadOutlined />, label: '导出交易组' },
                ...(canManage ? ([
                  { type: 'divider' },
                  { key: 'delete', icon: <DeleteOutlined />, label: '删除', danger: true },
                ] as NonNullable<MenuProps['items']>) : []),
              ],
              onClick: ({ key }) => onRowMenu(key, row),
            }}
          >
            <Button type="text" size="small" icon={<MoreOutlined />} loading={busyId === row.id}
              title="更多操作" />
          </Dropdown>
        </Space>
      ),
    },
  ]

  return (
    <Card
      title={<PageTitle text="挡板管理" topic="mock.list" />}
      styles={{ body: { paddingTop: 12 } }}
    >
      {/* S-281：单行排布——搜索框弹性伸展、筛选/按钮不折行；窄视口靠横向滚动兜底 */}
      <Space style={{ marginBottom: 12, display: 'flex', flexWrap: 'nowrap' }} wrap={false}>
        <Input
          allowClear
          prefix={<SearchOutlined />}
          placeholder="搜索名称 / 归属系统 / 说明"
          style={{ width: 300, maxWidth: '40vw' }}
          value={keyword}
          onChange={(event) => { setPageNum(1); setKeyword(event.target.value) }}
          onPressEnter={() => void load()}
        />
        <Select
          allowClear
          placeholder="按状态筛"
          style={{ width: 140 }}
          value={status || undefined}
          onChange={(value) => { setPageNum(1); setStatus(value ?? '') }}
          options={Object.entries(STATUS_LABEL).map(([value, label]) => ({ value, label }))}
        />
        <div style={{ flex: 1 }} />
        {canManage && selectedIds.length > 0 && (
          <Popconfirm title={`确认删除选中的 ${selectedIds.length} 个挡板？`} onConfirm={() => void batchRemove()}>
            <Button danger>批量删除（{selectedIds.length}）</Button>
          </Popconfirm>
        )}
        {canManage && (
          <Button type="primary" icon={<PlusOutlined />}
            onClick={() => {
              setEditing(null)
              form.resetFields()
              setFormOpen(true)
            }}>新建挡板</Button>
        )}
      </Space>

      <DataTable<MockRow>
        tableKey="mock.instances"
        user={{ hasPermission } as never}
        rowKey="id"
        rowSelection={canManage ? { selectedRowKeys: selectedIds, onChange: (keys) => setSelectedIds(keys as number[]) } : undefined}
        size="small"
        loading={loading}
        dataSource={rows}
        columns={columns}
        search={{
          placeholder: '在当前页内筛选',
          localFields: ['name', 'systemCode', 'description'],
        }}
        pagination={{
          current: pageNum,
          pageSize,
          total,
          showSizeChanger: true,
          pageSizeOptions: [10, 20, 50],
          showTotal: (count) => `共 ${count} 个挡板`,
          onChange: (page, size) => { setPageNum(page); setPageSize(size) },
        }}
      />

      <Typography.Paragraph type="secondary" style={{ marginTop: 12, marginBottom: 0, fontSize: 12 }}>
        「交易数」是这个挡板对外提供的交易条数——为 0 说明它还没对外提供任何接口。
        「最后生效」告诉你目标机上跑的是哪一版（从未生效就是还没投过去）。
        <br />
        **运行时**（启动 / 停止）管「这个挡板跑着没有」；**交易**（生效到目标机 / 导出交易组）
        管「它对外答什么」——改了交易规则只需要「生效到目标机」，不用重启。
      </Typography.Paragraph>

      {formOpen && (
        <Modal
          title={editing ? `编辑挡板 · ${editing.name}` : '新建挡板'}
          open={formOpen}
          onCancel={() => { setFormOpen(false); setEditing(null) }}
          onOk={() => form.submit()}
          confirmLoading={saving}
          destroyOnHidden
          width={620}
        >
          <MockInstanceForm
            http={http}
            form={form}
            editing={editing ? { ...editing, external: editing.external ?? 0, status: editing.status ?? 'UNKNOWN' } as MockInstanceRow : null}
            onSubmit={(values) => void save(values)}
          />
        </Modal>
      )}
    </Card>
  )
}

/** 时间格式化（后端回的是文本时间戳）。 */
function formatTime(value: string): string {
  const date = new Date(value.replace(' ', 'T'))
  if (Number.isNaN(date.getTime())) {
    return value
  }
  return date.toLocaleString('zh-CN', { hour12: false })
}
