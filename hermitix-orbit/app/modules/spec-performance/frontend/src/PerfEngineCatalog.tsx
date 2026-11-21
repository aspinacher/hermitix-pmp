import { useCallback, useEffect, useState } from 'react'
import {
  Button, Card, Form, Input, InputNumber, Modal, Popconfirm, Select, Space, Table, Tag,
  Tooltip, Typography, message,
} from 'antd'
import { DeleteOutlined, EditOutlined, PlusOutlined } from '@ant-design/icons'
import { PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 性能测试 › **引擎管理 › 引擎清单**页签（`/perf/engines`，**平台级页**，S-222）。
 *
 * <p>管的是**引擎类型**（jmeter / k6 / gatling / locust / 自定义）——「跑脚本用**哪种**
 * 压测工具」。与同一页的「安装包」页签是**同一件事的两面**：引擎是类型，包是它的版本。</p>
 *
 * <p><b>为什么此前没有这一页</b>：引擎清单此前是 {@code sys_config} 的 {@code perf.engines}
 * 一串文本——能改，但要**进配置页改文本**，不能增删改、不能带说明。
 * 用户要的是「<b>一个页面可以自定义添加压测引擎</b>」，故数据化成表并给它一个界面。</p>
 *
 * <p><b>引擎 id（code）是稳定键</b>：安装包与场景都按它引用，故<b>改不了</b>
 * （要换 id 请删了重建）——改了会让那些引用静默失效。</p>
 */
interface EngineRow {
  unitName?: string
  id: number
  code: string
  name: string
  scriptFormat: string
  language: string
  extension: string
  capabilities?: string
  description?: string
  builtin: number
  sortOrder: number
}

/** 高级配置能力码（S-108 口径）：引擎声明支持哪些块，前端按它显隐各块。 */
export const CAPABILITY_OPTIONS = [
  { value: 'listeners', label: '监听器白名单' },
  { value: 'engineVersion', label: '执行引擎版本' },
  { value: 'sink', label: '结果输出' },
  { value: 'hosts', label: '域名绑定' },
  { value: 'variables', label: '变量' },
]

export default function PerfEngineCatalog({ http, hasPermission, domain = 'PERF' }: PluginPageProps & { domain?: string }) {
  const [rows, setRows] = useState<EngineRow[]>([])
  const [loading, setLoading] = useState(false)
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<EngineRow | null>(null)
  const [form] = Form.useForm()

  const canManage = hasPermission('engine:manage:platform')

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<EngineRow[]>(`/api/v1/perf-engines/catalog?domain=${encodeURIComponent(domain)}`)) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http, domain])

  useEffect(() => { void load() }, [load])

  /** 新增：清空表单并打开弹窗。 */
  function create() {
    setEditing(null)
    form.resetFields()
    form.setFieldsValue({ language: 'plaintext', extension: 'txt', sortOrder: rows.length })
    setOpen(true)
  }

  /** 编辑：回填并打开弹窗（**code 不给改**——它是稳定键）。 */
  function edit(row: EngineRow) {
    setEditing(row)
    form.setFieldsValue({
      code: row.code,
      name: row.name,
      scriptFormat: row.scriptFormat,
      language: row.language,
      extension: row.extension,
      unitName: row.unitName,
      capabilities: row.capabilities ? row.capabilities.split(',').filter(Boolean) : [],
      description: row.description,
      sortOrder: row.sortOrder,
    })
    setOpen(true)
  }

  /** 保存（新增与编辑同一个口，按 id 有无分）。 */
  async function save() {
    const values = await form.validateFields()
    try {
      const capabilities = (values.capabilities as string[] | undefined)?.join(',') ?? ''
      if (editing) {
        await http.post('/api/v1/perf-engines/catalog', {
          id: editing.id,
          code: editing.code,
          name: values.name,
          scriptFormat: values.scriptFormat,
          language: values.language,
          extension: values.extension,
          unitName: values.unitName,
          capabilities,
          description: values.description,
          sortOrder: values.sortOrder ?? 0,
        })
        message.success(`引擎「${values.name}」已更新`)
      } else {
        await http.post('/api/v1/perf-engines/catalog', {
          domain,
          code: values.code,
          name: values.name,
          scriptFormat: values.scriptFormat,
          language: values.language,
          extension: values.extension,
          unitName: values.unitName,
          capabilities,
          description: values.description,
          sortOrder: values.sortOrder ?? 0,
        })
        message.success(`引擎「${values.name}」已添加`)
      }
      setOpen(false)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function remove(row: EngineRow) {
    try {
      await http.del(`/api/v1/perf-engines/catalog/${row.id}`)
      message.success(`引擎「${row.name}」已删除`)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <Card
      title={<PageTitle text="引擎清单" topic="perf.engineCatalog" />}
      extra={canManage && (
        <Button type="primary" icon={<PlusOutlined />} onClick={create}>新增引擎</Button>
      )}
    >
      <Table<EngineRow>
        size="small"
        rowKey="id"
        loading={loading}
        dataSource={rows}
        pagination={false}
        columns={[
          {
            title: '引擎 id', dataIndex: 'code', width: 140,
            render: (value: string, row: EngineRow) => (
              <Space size={4}>
                <Typography.Text strong>{value}</Typography.Text>
                {row.builtin === 1 && <Tag>内置</Tag>}
              </Space>
            ),
          },
          { title: '名称', dataIndex: 'name', width: 140 },
          {
            title: '脚本格式', dataIndex: 'scriptFormat', width: 110,
            render: (value: string) => <Tag color="blue">{value}</Tag>,
          },
          { title: '语言', dataIndex: 'language', width: 110 },
          { title: '扩展名', dataIndex: 'extension', width: 100 },
          {
            title: '高级配置能力', dataIndex: 'capabilities', ellipsis: true, minWidth: 180,
            render: (value?: string) => (
              value
                ? value.split(',').filter(Boolean).map((code) => (
                  <Tag key={code}>{CAPABILITY_OPTIONS.find((c) => c.value === code)?.label ?? code}</Tag>
                ))
                : <Typography.Text type="secondary">只有通用块</Typography.Text>
            ),
          },
          {
            title: '说明', dataIndex: 'description', ellipsis: true, minWidth: 160,
            render: (value?: string) => value || '—',
          },
          {
            title: '操作', key: 'actions', width: 130, fixed: 'right' as const,
            render: (_: unknown, row: EngineRow) => (
              <Space size={4}>
                {canManage && (
                  <Button type="link" icon={<EditOutlined />} onClick={() => edit(row)}>编辑</Button>
                )}
                {canManage && (
                  <Popconfirm
                    title={`删除引擎 ${row.name}？`}
                    disabled={row.builtin === 1}
                    onConfirm={() => void remove(row)}
                  >
                    <Button type="link" danger icon={<DeleteOutlined />} disabled={row.builtin === 1}>
                      删除
                    </Button>
                  </Popconfirm>
                )}
              </Space>
            ),
          },
        ]}
      />
      <Typography.Paragraph type="secondary" style={{ marginTop: 12, marginBottom: 0 }}>
        **引擎 id** 是稳定键（安装包与场景都按它引用），**改不了**——要换 id 请删了重建。
        脚本格式决定编辑器按什么形态打开脚本（<Typography.Text code>jmx</Typography.Text> 走元件树，
        其它走代码编辑器）；高级配置能力决定高级配置页**显显哪些块**。
      </Typography.Paragraph>

      <Modal
        title={editing ? `编辑引擎 · ${editing.name}` : '新增引擎'}
        open={open}
        onCancel={() => setOpen(false)}
        onOk={() => void save()}
        okText="保存"
        cancelText="取消"
        destroyOnClose
      >
        <Form form={form} layout="vertical">
          <Form.Item name="code" label="引擎 id"
            rules={[{ required: !editing, message: '请输入引擎 id' }]}>
            {/* **编辑时不给改**（稳定键）——用 disabled 而不是隐藏，让用户看得见它是什么 */}
            <Input id="engine-code" disabled={!!editing}
              placeholder="小写字母 / 数字 / 下划线 / 连字符，如 jmeter、k6" />
          </Form.Item>
          <Form.Item name="name" label="名称" rules={[{ required: true, message: '请输入名称' }]}>
            <Input id="engine-name" placeholder="如 JMeter、k6、自研引擎" />
          </Form.Item>
          <Form.Item name="scriptFormat" label="脚本格式"
            rules={[{ required: true, message: '请输入脚本格式' }]}
            extra="决定编辑器按什么形态打开：jmx 走元件树，k6 / js / scala 等走代码编辑器">
            <Input id="engine-script-format" placeholder="jmx / k6 / js / scala" />
          </Form.Item>
          <Space size={10} wrap>
            <Form.Item name="language" label="编辑器语言">
              <Select id="engine-language" style={{ width: 160 }}
                options={[
                  { value: 'plaintext', label: 'plaintext' },
                  { value: 'xml', label: 'xml' },
                  { value: 'javascript', label: 'javascript' },
                  { value: 'typescript', label: 'typescript' },
                  { value: 'python', label: 'python' },
                  { value: 'scala', label: 'scala' },
                  { value: 'java', label: 'java' },
                  { value: 'groovy', label: 'groovy' },
                ]} />
            </Form.Item>
            <Form.Item name="unitName" label="测试单元叫法">
              <Input id="engine-unit-name" placeholder="默认「测试单元」；如 线程组 / executor" />
            </Form.Item>
            <Form.Item name="extension" label="脚本扩展名">
              <Input id="engine-extension" style={{ width: 120 }} placeholder="jmx / js / py" />
            </Form.Item>
            <Form.Item name="sortOrder" label="排序">
              <InputNumber id="engine-sort-order" min={0} style={{ width: 90 }} />
            </Form.Item>
          </Space>
          <Form.Item name="capabilities" label="高级配置能力"
            extra="声明这个引擎**真能生效**的高级配置块；不声明＝只有通用块（超时 / 响应码 / 日志级别 / 参数化）">
            <Select id="engine-capabilities" mode="multiple" allowClear
              placeholder="选这个引擎支持的高级配置块"
              options={CAPABILITY_OPTIONS} />
          </Form.Item>
          <Form.Item name="description" label="说明">
            <Input.TextArea id="engine-description" rows={3} placeholder="这个引擎是什么、怎么用" />
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  )
}
