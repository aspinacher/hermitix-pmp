import { useCallback, useEffect, useState } from 'react'
import {
  Alert, Button, Card, Form, Input, Modal, Popconfirm, Result, Space, Switch, Tag, Tooltip, Typography, message,
} from 'antd'
import { PlusOutlined } from '@ant-design/icons'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { LoadErrorAlert } from './common'
import { LONG_TEXT_ELLIPSIS, type Connector, type ConnectorTestResult } from './types'

/**
 * 外部连接器（开放集成域 M05，路由 `open.connectors`）。
 *
 * <p><b>接口面</b>：{@code GET/POST /api/v1/open/connectors}、
 * {@code PUT/DELETE /api/v1/open/connectors/{id}}、
 * {@code POST /api/v1/open/connectors/{id}/test}（连通性探测）。</p>
 *
 * <p><b>「测试连接」不真连外部</b>：后端只回显探测结论（{@code {ok, message}}），
 * 因此结果用弹窗原样呈现——把后端给的说明原样透出，不加工成「成功/失败」两色了事，
 * 因为外部系统不可达的原因往往就写在那句说明里。</p>
 */
export default function ConnectorList({ http, hasPermission, user }: PluginPageProps) {
  const canManage = hasPermission('open:connector:manage')
  const [rows, setRows] = useState<Connector[]>([])
  const [loading, setLoading] = useState(false)
  const [loadError, setLoadError] = useState<unknown>(null)
  const [editing, setEditing] = useState<Connector | null>(null)
  const [formOpen, setFormOpen] = useState(false)
  const [saving, setSaving] = useState(false)
  /** 正在测试的连接器 id（行内按钮 loading 态）；id 是 ULID 字符串 */
  const [testingId, setTestingId] = useState<string | null>(null)
  /** 测试结果弹窗 */
  const [testResult, setTestResult] = useState<{ name: string; result: ConnectorTestResult } | null>(null)
  const [form] = Form.useForm<{
    type: string
    name: string
    endpoint: string
    config?: string
    enabled?: boolean
  }>()

  const load = useCallback(async () => {
    setLoading(true)
    setLoadError(null)
    try {
      // 列表回包两种形状都认（裸数组 / {list:[...]}）——契约给的是数组，但后端若改成
      // 分页对象也不至于白屏（与 notification 的列表页同一写法）。
      const data = await http.get<Connector[] | { list?: Connector[] }>('/api/v1/open/connectors')
      setRows(Array.isArray(data) ? data : (data?.list ?? []))
    } catch (cause) {
      setLoadError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => {
    void load()
  }, [load])

  /**
   * 表单填充改在**弹窗打开后**执行（`destroyOnHidden` 下先填会打到未连接的 form 实例，
   * antd 报警）——与既有页面的 S-298 修法一致。
   */
  useEffect(() => {
    if (!formOpen) {
      return
    }
    if (editing) {
      form.setFieldsValue({
        type: editing.type ?? '',
        name: editing.name,
        endpoint: editing.endpoint ?? '',
        config: '',
        enabled: editing.enabled ?? true,
      })
    } else {
      form.resetFields()
      form.setFieldsValue({ enabled: true })
    }
  }, [formOpen, editing, form])

  function openCreate() {
    setEditing(null)
    setFormOpen(true)
  }

  function openEdit(row: Connector) {
    setEditing(row)
    setFormOpen(true)
  }

  async function submit(values: {
    type: string
    name: string
    endpoint: string
    config?: string
    enabled?: boolean
  }) {
    setSaving(true)
    try {
      const body: Record<string, unknown> = {
        type: values.type.trim(),
        name: values.name.trim(),
        endpoint: values.endpoint.trim(),
        enabled: values.enabled ?? true,
      }
      // config 是 JSON 文本：留空 = 不带该字段（后端未实现 config 时也不该因此报错）
      const config = (values.config ?? '').trim()
      if (config) {
        try {
          body.config = JSON.parse(config)
        } catch {
          message.error('附加配置不是合法的 JSON，请检查后重试')
          return
        }
      }
      if (editing) {
        await http.put(`/api/v1/open/connectors/${editing.id}`, body)
        message.success('连接器已更新')
      } else {
        await http.post('/api/v1/open/connectors', body)
        message.success('连接器已创建')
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

  /**
   * 启停：走同一 PUT。
   *
   * <p><b>带上行的其余字段</b>（而非只发 {@code enabled}）：契约里 type/name/endpoint/config/enabled
   * 都标成可选，那是「部分更新」的约定；但万一后端按「整体覆盖」实现，只发 enabled 就会把名称与端点清空。
   * 多带几个已知字段在两种语义下结果一致，故取稳妥的那种。</p>
   *
   * <p>config 传不了：列表响应里没有它（也不该回显），故不在此带上——它只在编辑表单里显式填写时才发。</p>
   */
  async function toggle(row: Connector, enabled: boolean) {
    try {
      await http.put(`/api/v1/open/connectors/${row.id}`, {
        type: row.type ?? '',
        name: row.name,
        endpoint: row.endpoint ?? '',
        enabled,
      })
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function remove(row: Connector) {
    try {
      await http.del(`/api/v1/open/connectors/${row.id}`)
      message.success(`已删除连接器「${row.name}」`)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 测试连接：后端只回显探测结论，不真连外部系统。 */
  async function test(row: Connector) {
    setTestingId(row.id)
    try {
      const result = await http.post<ConnectorTestResult>(`/api/v1/open/connectors/${row.id}/test`)
      setTestResult({ name: row.name, result: result ?? { ok: false } })
    } catch (cause) {
      showError(cause)
    } finally {
      setTestingId(null)
    }
  }

  const columns: DataTableColumn<Connector>[] = [
    { title: '名称', dataIndex: 'name', sortable: true, minWidth: 140 },
    {
      title: '类型',
      dataIndex: 'type',
      sortable: true,
      width: 120,
      render: (type?: string) =>
        type ? <Tag color="cyan">{type}</Tag> : <Typography.Text type="secondary">—</Typography.Text>,
    },
    {
      title: '端点',
      dataIndex: 'endpoint',
      minWidth: 200,
      ellipsis: LONG_TEXT_ELLIPSIS,
      render: (endpoint?: string) =>
        endpoint ? (
          <Tooltip title={endpoint}>
            <Typography.Text copyable={{ text: endpoint }} style={{ fontSize: 12 }}>{endpoint}</Typography.Text>
          </Tooltip>
        ) : (
          <Typography.Text type="secondary">—</Typography.Text>
        ),
    },
    {
      title: '启用',
      dataIndex: 'enabled',
      sortable: true,
      width: 100,
      render: (enabled: boolean | undefined, row) =>
        canManage ? (
          <Switch
            size="small"
            checked={enabled ?? false}
            onChange={(checked) => void toggle(row, checked)}
          />
        ) : (
          <Tag color={enabled ? 'green' : 'default'}>{enabled ? '已启用' : '已停用'}</Tag>
        ),
    },
    { title: '更新时间', dataIndex: 'updateTime', sortable: true, width: 180 },
    ...(canManage
      ? [
          {
            title: '操作',
            key: 'actions',
            width: 200,
            resizable: false,
            render: (_: unknown, row: Connector) => (
              <Space size={4}>
                <Button
                  type="link"
                  size="small"
                  loading={testingId === row.id}
                  onClick={() => void test(row)}
                >
                  测试连接
                </Button>
                <Button type="link" size="small" onClick={() => openEdit(row)}>
                  编辑
                </Button>
                <Popconfirm
                  title="删除该连接器？"
                  description="删除后与外部系统的同步配置一并清除，不可恢复。"
                  okText="删除"
                  okType="danger"
                  cancelText="取消"
                  onConfirm={() => void remove(row)}
                >
                  <Button type="link" size="small" danger>
                    删除
                  </Button>
                </Popconfirm>
              </Space>
            ),
          },
        ]
      : []),
  ]

  return (
    <Card
      title={<PageTitle text="外部连接器" topic="open.connectors" />}
      extra={
        canManage && (
          <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>
            新建连接器
          </Button>
        )
      }
    >
      <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
        平台与外部系统（Jira 类）同步数据的连接配置。「测试连接」由后端回显探测结论，便于确认端点与凭据是否可用。
      </Typography.Paragraph>

      {loadError ? (
        <LoadErrorAlert error={loadError} onRetry={() => void load()} what="外部连接器列表" />
      ) : (
        <DataTable<Connector>
          tableKey="open.connectors"
          user={user}
          rowKey="id"
          columns={columns}
          dataSource={rows}
          loading={loading}
          search={{
            placeholder: '搜索名称 / 类型 / 端点',
            localFields: ['name', 'type', 'endpoint'],
          }}
          locale={{
            emptyText: (
              <div style={{ padding: '24px 0' }}>
                <Typography.Text type="secondary">
                  还没有外部连接器——点右上角「新建连接器」接上第一个外部系统。
                </Typography.Text>
              </div>
            ),
          }}
          pagination={{
            pageSize: 20,
            showSizeChanger: true,
            showTotal: (count) => `共 ${count} 条`,
          }}
        />
      )}

      <Modal
        title={editing ? '编辑外部连接器' : '新建外部连接器'}
        open={formOpen}
        onCancel={() => {
          setFormOpen(false)
          setEditing(null)
        }}
        onOk={() => form.submit()}
        confirmLoading={saving}
        okText={editing ? '保存' : '创建'}
        cancelText="取消"
        destroyOnHidden
      >
        <Form form={form} layout="vertical" onFinish={submit}>
          <Form.Item
            name="type"
            label="类型"
            extra="连接器类型标识（如 JIRA）。同类型的连接器共用一套凭据约定。"
            rules={[{ required: true, message: '请输入连接器类型' }]}
          >
            <Input id="type" placeholder="如 JIRA" maxLength={32} />
          </Form.Item>
          <Form.Item
            name="name"
            label="名称"
            rules={[{ required: true, message: '请输入连接器名称' }]}
          >
            <Input id="name" placeholder="如：研发缺陷系统" maxLength={64} />
          </Form.Item>
          <Form.Item
            name="endpoint"
            label="端点地址"
            extra="外部系统的接口根地址。"
            rules={[
              { required: true, message: '请输入端点地址' },
              {
                pattern: /^https?:\/\/\S+$/i,
                message: '端点地址须以 http:// 或 https:// 开头',
              },
            ]}
          >
            <Input id="endpoint" placeholder="https://jira.example.com" />
          </Form.Item>
          <Form.Item
            name="config"
            label="附加配置（可选，JSON）"
            extra="如凭据等非敏感参数；敏感字段由平台单独保管。留空 = 不带该字段。"
          >
            <Input.TextArea id="config" autoSize={{ minRows: 3, maxRows: 8 }} placeholder='{"project": "TEST"}' />
          </Form.Item>
          <Form.Item name="enabled" label="启用" valuePropName="checked">
            <Switch id="enabled" />
          </Form.Item>
        </Form>
      </Modal>

      {testResult && (
        <Modal
          title={`测试连接 · ${testResult.name}`}
          open
          onCancel={() => setTestResult(null)}
          onOk={() => setTestResult(null)}
          okText="知道了"
          cancelButtonProps={{ style: { display: 'none' } }}
          destroyOnHidden
        >
          <Result
            status={testResult.result.ok ? 'success' : 'warning'}
            title={testResult.result.ok ? '连接可用' : '连接不可用'}
            subTitle={testResult.result.message || '（后端未返回说明）'}
          />
          <Alert
            type="info"
            showIcon
            message="本平台的「测试连接」由后端回显探测结论，不会真正向外部系统发起请求。"
          />
        </Modal>
      )}
    </Card>
  )
}
