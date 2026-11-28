import { useCallback, useEffect, useState } from 'react'
import {
  Button, Card, Form, Input, Modal, Popconfirm, Select, Space, Switch, Tag, Tooltip, Typography, message,
} from 'antd'
import { PlusOutlined } from '@ant-design/icons'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { LoadErrorAlert, SecretRevealModal } from './common'
import WebhookDeliveriesDrawer from './WebhookDeliveriesDrawer'
import { LONG_TEXT_ELLIPSIS, type Webhook } from './types'

/**
 * Webhook 订阅（开放集成域 M05，路由 `open.webhooks`）。
 *
 * <p><b>接口面</b>：{@code GET/POST /api/v1/open/webhooks}、
 * {@code PUT/DELETE /api/v1/open/webhooks/{id}}、
 * {@code GET /api/v1/open/webhooks/{id}/deliveries}（投递日志，权限 {@code open:webhook:view}）。</p>
 *
 * <p><b>签名密钥只显一次</b>：订阅创建后平台只存哈希、只回掩码；明文仅在创建/编辑的那一次响应里返回，
 * 故本页用独立弹窗展示并要求用户确认后才关闭。</p>
 *
 * <p><b>投递日志放抽屉而不是新页面</b>：日志是「顺着某个订阅往下看」的上下文，
 * 抽屉保留了「我在看哪个订阅」这个上下文，跳页就丢了。</p>
 */
export default function WebhookList({ http, hasPermission, user }: PluginPageProps) {
  const canManage = hasPermission('open:webhook:manage')
  const canViewDeliveries = hasPermission('open:webhook:view') || canManage
  const [rows, setRows] = useState<Webhook[]>([])
  const [loading, setLoading] = useState(false)
  const [loadError, setLoadError] = useState<unknown>(null)
  const [editing, setEditing] = useState<Webhook | null>(null)
  const [formOpen, setFormOpen] = useState(false)
  const [saving, setSaving] = useState(false)
  /** 明文签名密钥：仅在弹窗打开期间存在于内存 */
  const [revealed, setRevealed] = useState<{ secret: string; title: string } | null>(null)
  /** 投递日志抽屉的目标订阅 */
  const [deliveryTarget, setDeliveryTarget] = useState<Webhook | null>(null)
  const [form] = Form.useForm<{
    name: string
    events?: string[]
    url: string
    enabled?: boolean
  }>()

  const load = useCallback(async () => {
    setLoading(true)
    setLoadError(null)
    try {
      // 列表回包两种形状都认（裸数组 / {list:[...]}）——契约给的是数组，但后端若改成
      // 分页对象也不至于白屏（与 notification 的列表页同一写法）。
      const data = await http.get<Webhook[] | { list?: Webhook[] }>('/api/v1/open/webhooks')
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
   * 表单填充改在**弹窗打开后**执行——`destroyOnHidden` 下「先 setFieldsValue 再开窗」打的是
   * 未连接的 form 实例（antd 报警）。与既有页面的 S-298 修法一致。
   */
  useEffect(() => {
    if (!formOpen) {
      return
    }
    if (editing) {
      form.setFieldsValue({
        name: editing.name,
        events: editing.events ?? [],
        url: editing.url ?? '',
        enabled: editing.enabled ?? true,
      })
    } else {
      form.resetFields()
      form.setFieldsValue({ events: [], enabled: true })
    }
  }, [formOpen, editing, form])

  function openCreate() {
    setEditing(null)
    setFormOpen(true)
  }

  function openEdit(row: Webhook) {
    setEditing(row)
    setFormOpen(true)
  }

  async function submit(values: { name: string; events?: string[]; url: string; enabled?: boolean }) {
    setSaving(true)
    try {
      const body: Record<string, unknown> = {
        name: values.name.trim(),
        // 空数组 = 订阅全部事件（后端按空数组处理）
        events: values.events ?? [],
        url: values.url.trim(),
        enabled: values.enabled ?? true,
      }
      if (editing) {
        const updated = await http.put<{ secret?: string }>(`/api/v1/open/webhooks/${editing.id}`, body)
        setFormOpen(false)
        setEditing(null)
        if (updated?.secret) {
          setRevealed({ secret: updated.secret, title: '签名密钥已更新' })
        } else {
          message.success('订阅已更新')
        }
      } else {
        const created = await http.post<{ secret?: string }>('/api/v1/open/webhooks', body)
        setFormOpen(false)
        form.resetFields()
        if (created?.secret) {
          setRevealed({ secret: created.secret, title: '订阅已创建' })
        } else {
          message.success('订阅已创建')
        }
      }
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
   * <p><b>带上行的其余字段</b>（而非只发 {@code enabled}）：契约把 name/events/url/enabled 都标成可选，
   * 那是「部分更新」的约定；但万一后端按「整体覆盖」实现，只发 enabled 就会把名称与事件清空。
   * 多带几个已知字段在两种语义下结果一致，故取稳妥的那种。</p>
   */
  async function toggle(row: Webhook, enabled: boolean) {
    try {
      await http.put(`/api/v1/open/webhooks/${row.id}`, {
        name: row.name,
        events: row.events ?? [],
        url: row.url ?? '',
        enabled,
      })
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function remove(row: Webhook) {
    try {
      await http.del(`/api/v1/open/webhooks/${row.id}`)
      message.success(`已删除订阅「${row.name}」`)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  const columns: DataTableColumn<Webhook>[] = [
    { title: '名称', dataIndex: 'name', sortable: true, minWidth: 140 },
    {
      title: '订阅事件',
      dataIndex: 'events',
      width: 220,
      render: (events?: string[]) =>
        !events || events.length === 0 ? (
          <Tag color="blue">全部事件</Tag>
        ) : (
          <Space size={4} wrap>
            {events.slice(0, 3).map((event) => (
              <Tag key={event}>{event}</Tag>
            ))}
            {events.length > 3 && (
              <Tooltip title={events.slice(3).join('、')}>
                <Tag>+{events.length - 3}</Tag>
              </Tooltip>
            )}
          </Space>
        ),
    },
    {
      title: '回调地址',
      dataIndex: 'url',
      minWidth: 200,
      ellipsis: LONG_TEXT_ELLIPSIS,
      render: (url?: string) =>
        url ? (
          <Tooltip title={url}>
            <Typography.Text copyable={{ text: url }} style={{ fontSize: 12 }}>{url}</Typography.Text>
          </Tooltip>
        ) : (
          <Typography.Text type="secondary">—</Typography.Text>
        ),
    },
    {
      title: '签名密钥',
      dataIndex: 'maskedSecret',
      width: 170,
      ellipsis: LONG_TEXT_ELLIPSIS,
      render: (masked?: string) =>
        masked ? (
          <Tooltip title={masked}>
            <Typography.Text code style={{ fontSize: 12 }}>{masked}</Typography.Text>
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
    ...(canManage || canViewDeliveries
      ? [
          {
            title: '操作',
            key: 'actions',
            width: 210,
            resizable: false,
            render: (_: unknown, row: Webhook) => (
              <Space size={4}>
                {canViewDeliveries && (
                  <Button type="link" size="small" onClick={() => setDeliveryTarget(row)}>
                    投递记录
                  </Button>
                )}
                {canManage && (
                  <>
                    <Button type="link" size="small" onClick={() => openEdit(row)}>
                      编辑
                    </Button>
                    <Popconfirm
                      title="删除该订阅？"
                      description="删除后不再向该地址推送事件，投递历史一并清除。"
                      okText="删除"
                      okType="danger"
                      cancelText="取消"
                      onConfirm={() => void remove(row)}
                    >
                      <Button type="link" size="small" danger>
                        删除
                      </Button>
                    </Popconfirm>
                  </>
                )}
              </Space>
            ),
          },
        ]
      : []),
  ]

  return (
    <Card
      title={<PageTitle text="Webhook 订阅" topic="open.webhooks" />}
      extra={
        canManage && (
          <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>
            新建订阅
          </Button>
        )
      }
    >
      <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
        平台向外部地址推送订阅的事件（事件类型留空 = 订阅全部）。签名密钥明文只在创建 / 编辑时展示一次，
        请立即保存。
      </Typography.Paragraph>

      {loadError ? (
        <LoadErrorAlert error={loadError} onRetry={() => void load()} what="Webhook 订阅列表" />
      ) : (
        <DataTable<Webhook>
          tableKey="open.webhooks"
          user={user}
          rowKey="id"
          columns={columns}
          dataSource={rows}
          loading={loading}
          search={{
            placeholder: '搜索订阅名称 / 回调地址',
            localFields: ['name', 'url'],
          }}
          locale={{
            emptyText: (
              <div style={{ padding: '24px 0' }}>
                <Typography.Text type="secondary">
                  还没有 Webhook 订阅——点右上角「新建订阅」接上第一个外部地址。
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
        title={editing ? '编辑 Webhook 订阅' : '新建 Webhook 订阅'}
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
            name="name"
            label="名称"
            rules={[{ required: true, message: '请输入订阅名称' }]}
          >
            <Input id="name" placeholder="如：缺陷系统同步" maxLength={64} />
          </Form.Item>
          <Form.Item
            name="url"
            label="回调地址"
            extra="平台以 POST 推送事件 JSON 到该地址。"
            rules={[
              { required: true, message: '请输入回调地址' },
              {
                pattern: /^https?:\/\/\S+$/i,
                message: '回调地址须以 http:// 或 https:// 开头',
              },
            ]}
          >
            <Input id="url" placeholder="https://example.com/hooks/orbit" />
          </Form.Item>
          <Form.Item
            name="events"
            label="订阅事件"
            extra="留空 = 订阅全部事件；事件名形如 模块.对象.动作，输入后回车即可添加。"
          >
            <Select
              id="events"
              mode="tags"
              allowClear
              placeholder="全部事件"
              tokenSeparators={[',', ' ']}
              notFoundContent={null}
            />
          </Form.Item>
          <Form.Item name="enabled" label="启用" valuePropName="checked">
            <Switch id="enabled" />
          </Form.Item>
        </Form>
      </Modal>

      {revealed && (
        <SecretRevealModal
          open
          secret={revealed.secret}
          title={revealed.title}
          extra={
            <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
              订阅方需用该密钥校验平台推送的签名；平台只存哈希，明文无法再次查看。
            </Typography.Paragraph>
          }
          onClose={() => setRevealed(null)}
        />
      )}

      <WebhookDeliveriesDrawer
        http={http}
        webhookId={deliveryTarget?.id ?? null}
        webhookName={deliveryTarget?.name ?? ''}
        onClose={() => setDeliveryTarget(null)}
      />
    </Card>
  )
}
