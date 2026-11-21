import { useCallback, useEffect, useState } from 'react'
import {
  Badge, Button, Card, Form, Input, Modal, Popconfirm, Select, Space, Switch, Tag, Typography, message } from 'antd'
import { DataTable, OptionDictEditor, useOptions, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import ChannelRecordsDrawer from './ChannelRecordsDrawer'

/**
 * 通知渠道。
 *
 * <p>`GET/POST/PUT/DELETE /api/v1/notification-channels`，外加 `POST /{id}/test` 发一条测试消息。</p>
 *
 * <p><b>配置脱敏与更新语义</b>：响应里的 `config` 对敏感键（键名含 secret/token/password/passwd）
 * 以 `******` 回显；因此**编辑时留空 `config` 表示保留原配置**（把掩码回传只会把密钥写成星号），
 * 填了则整体替换。</p>
 */
interface Channel {
  id: number
  name: string
  /** 渠道类型：EMAIL / WEBHOOK */
  type: string
  enabled: boolean
  config?: Record<string, unknown>
  /** 订阅的事件类别码（S-78）；空数组 = 未设规则 = 收全部 */
  events?: string[]
  createTime?: string
  updateTime?: string
}

/** 事件类别目录项（`GET /api/v1/notification-events`） */
interface EventOption {
  code: string
  label: string
}

/** 渠道类型显示名的内置默认（`值:显示名` 逗号串）；实现侧只有 EMAIL / WEBHOOK 两种。 */
const DEFAULT_CHANNEL_TYPES = 'EMAIL:邮件,WEBHOOK:Webhook'

export default function ChannelList({ http, hasPermission, user, isAdmin }: PluginPageProps) {
  const [rows, setRows] = useState<Channel[]>([])
  const [loading, setLoading] = useState(false)
  const [editing, setEditing] = useState<Channel | null>(null)
  const [creating, setCreating] = useState(false)
  const [saving, setSaving] = useState(false)
  const [testingId, setTestingId] = useState<number | null>(null)
  /** 事件类别目录（S-78）：一次取回，供「订阅事件」多选与列表列显示用 */
  const [events, setEvents] = useState<EventOption[]>([])
  const [form] = Form.useForm()
  /** S-196③：发送记录抽屉的目标渠道（null = 关） */
  const [recordsChannel, setRecordsChannel] = useState<Channel | null>(null)

  const canManage = hasPermission('notification:manage')
  const canCreate = hasPermission('notification:create')
  const canEdit = hasPermission('notification:edit')
  const canDelete = hasPermission('notification:delete')
  const { options: channelTypes, reload: reloadChannelTypes } = useOptions(
    http, 'notification.channelTypes.options', DEFAULT_CHANNEL_TYPES,
  )

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const data = await http.get<Channel[] | { list: Channel[] }>('/api/v1/notification-channels')
      setRows(Array.isArray(data) ? data : (data?.list ?? []))
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => {
    void load()
  }, [load])

  useEffect(() => {
    http.get<EventOption[]>('/api/v1/notification-events')
      .then((data) => setEvents(data ?? []))
      .catch(() => setEvents([]))
  }, [http])

  useEffect(() => {
    if (!creating) return
    if (editing) {
      form.setFieldsValue({
        name: editing.name,
        type: editing.type,
        enabled: editing.enabled,
        events: editing.events ?? [],
        // 配置留空 = 保留原值（见上方脱敏说明）
        config: '',
      })
    } else {
      form.resetFields()
      form.setFieldsValue({ type: 'EMAIL', enabled: true, events: [] })
    }
  }, [creating, editing])

  // S-298：表单填充改在**弹窗打开后**执行（useEffect 时序）——destroyOnHidden 下
  // 「先 setFieldsValue 再 setCreating」打的是未连接的 form 实例（antd 报警）。
  function openCreate() {
    setEditing(null)
    setCreating(true)
  }

  function openEdit(channel: Channel) {
    setEditing(channel)
    setCreating(true)
  }

  async function submit(values: { name: string; type: string; enabled: boolean; events?: string[]; config?: string }) {
    setSaving(true)
    try {
      const body: Record<string, unknown> = {
        name: values.name,
        type: values.type,
        enabled: values.enabled,
        // 空数组 = 清空订阅 = 收全部事件（S-78）
        events: values.events ?? [],
      }
      // 只有真正填了配置才带上该字段；空字符串视为「不修改」
      if (values.config && values.config.trim()) {
        body.config = JSON.parse(values.config)
      }
      if (editing) {
        await http.put(`/api/v1/notification-channels/${editing.id}`, body)
        message.success('渠道已更新')
      } else {
        await http.post('/api/v1/notification-channels', body)
        message.success('渠道已创建')
      }
      setCreating(false)
      setEditing(null)
      await load()
    } catch (cause) {
      message.error(
        cause instanceof SyntaxError ? '配置不是合法的 JSON' : (cause as Error).message,
      )
    } finally {
      setSaving(false)
    }
  }

  async function toggle(channel: Channel, enabled: boolean) {
    try {
      await http.put(`/api/v1/notification-channels/${channel.id}`, { enabled })
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function remove(channel: Channel) {
    try {
      await http.del(`/api/v1/notification-channels/${channel.id}`)
      message.success('渠道已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function test(channel: Channel) {
    setTestingId(channel.id)
    try {
      await http.post(`/api/v1/notification-channels/${channel.id}/test`)
      message.success('测试消息已发出')
    } catch (cause) {
      showError(cause)
    } finally {
      setTestingId(null)
    }
  }

  const columns: DataTableColumn<Channel>[] = [
    { title: '渠道名称', dataIndex: 'name', sortable: true },
    {
      title: '类型',
      dataIndex: 'type', sortable: true,
      width: 120,
      render: (type: string) => <Tag>{channelTypes.find((t) => t.value === type)?.label ?? type}</Tag>,
    },
    {
      title: '订阅事件',
      dataIndex: 'events',
      width: 200,
      render: (codes?: string[]) =>
        (codes ?? []).length === 0 ? (
          <Typography.Text type="secondary">全部</Typography.Text>
        ) : (
          <Space size={4} wrap>
            {(codes ?? []).map((code) => (
              <Tag key={code}>{events.find((item) => item.code === code)?.label ?? code}</Tag>
            ))}
          </Space>
        ),
    },
    {
      title: '配置',
      dataIndex: 'config', sortable: true,
      render: (config?: Record<string, unknown>) =>
        config && Object.keys(config).length > 0 ? (
          <Space orientation="vertical" size={0}>
            {Object.entries(config).map(([key, value]) => (
              <Typography.Text key={key} style={{ fontSize: 12 }} code>
                {key}: {String(value)}
              </Typography.Text>
            ))}
          </Space>
        ) : (
          <Typography.Text type="secondary">—</Typography.Text>
        ),
    },
    {
      title: '启用',
      dataIndex: 'enabled', sortable: true,
      width: 100,
      render: (enabled: boolean, channel) =>
        canEdit ? (
          <Switch checked={enabled} onChange={(checked) => void toggle(channel, checked)} />
        ) : (
          <Badge status={enabled ? 'success' : 'default'} text={enabled ? '已启用' : '已停用'} />
        ),
    },
    { title: '更新时间', dataIndex: 'updateTime', sortable: true, width: 180, render: (value?: string) => value ?? '—' },
    ...(canManage || canEdit || canDelete
      ? [
          {
            title: '操作',
            key: 'actions',
            width: 200,
            render: (_: unknown, channel: Channel) => (
              <Space size={4}>
                  <Button type="link" onClick={() => setRecordsChannel(channel)}>记录</Button>
                {canManage && (
                  <Button type="link" loading={testingId === channel.id} onClick={() => void test(channel)}>
                    测试
                  </Button>
                )}
                {canEdit && (
                  <Button type="link" onClick={() => openEdit(channel)}>
                    编辑
                  </Button>
                )}
                {canDelete && (
                  <Popconfirm title="删除该渠道？" onConfirm={() => void remove(channel)}>
                    <Button type="link" danger>
                      删除
                    </Button>
                  </Popconfirm>
                )}
              </Space>
            ),
          },
        ]
      : []),
  ]

  return (
    <Card
      title={<PageTitle text="通知渠道" topic="notification.list" />}
      extra={
        <Space>
          {isAdmin && (
            <OptionDictEditor
              http={http}
              configKey="notification.channelTypes.options"
              fallback={DEFAULT_CHANNEL_TYPES}
              label="渠道类型显示名"
              onSaved={reloadChannelTypes}
            />
          )}
          {canCreate && (
            <Button type="primary" onClick={openCreate}>
              新建渠道
            </Button>
          )}
        </Space>
      }
    >
      <DataTable tableKey="notification.channels" user={user} rowKey="id" columns={columns} dataSource={rows} loading={loading} pagination={false} />

      <Modal
        title={editing ? '编辑渠道' : '新建渠道'}
        open={creating}
        onCancel={() => {
          setCreating(false)
          setEditing(null)
        }}
        confirmLoading={saving}
        onOk={() => form.submit()}
        destroyOnHidden
      >
        <Form form={form} layout="vertical" onFinish={submit}>
          <Form.Item name="name" label="渠道名称" rules={[{ required: true, message: '请输入渠道名称' }]}>
            <Input id="name" placeholder="如：测试组邮件组" />
          </Form.Item>
          <Form.Item name="type" label="渠道类型" rules={[{ required: true }]}>
            <Select id="type" options={channelTypes} />
          </Form.Item>
          <Form.Item name="enabled" label="启用" valuePropName="checked">
            <Switch id="enabled" />
          </Form.Item>
          <Form.Item name="events" label="订阅事件" extra="不选 = 收全部事件；选了 = 只收所选类别">
            <Select
              id="events"
              mode="multiple"
              allowClear
              placeholder="全部事件"
              options={events.map((item) => ({ value: item.code, label: item.label }))}
            />
          </Form.Item>
          <Form.Item
            name="config"
            label="配置（JSON）"
            extra={
              editing
                ? '留空表示保留原配置（密钥类字段回显为掩码，回传会把密钥写成掩码）'
                : '邮件：{"to":["a@b.com"]}；Webhook：{"url":"https://...","secret":"加签密钥",'
                  + '"sign":"DINGTALK|NONE","minIntervalMs":0}'
            }
          >
            <Input.TextArea id="config" autoSize={{ minRows: 5, maxRows: 12 }} placeholder={editing ? '留空 = 不修改' : '{}'} />
          </Form.Item>
        </Form>
      </Modal>
          <ChannelRecordsDrawer
        http={http}
        channelId={recordsChannel?.id ?? null}
        channelName={recordsChannel?.name ?? ''}
        onClose={() => setRecordsChannel(null)}
      />
      </Card>
  )
}
