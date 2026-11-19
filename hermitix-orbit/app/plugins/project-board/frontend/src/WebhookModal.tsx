import { useCallback, useEffect, useState } from 'react'
import { Button, Input, Modal, Popconfirm, Select, Space, Switch, Tag, Typography, message } from 'antd'
import { PlusOutlined } from '@ant-design/icons'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { showError } from '@hermitix-orbit/plugin-ui'

/**
 * 项目 Webhook 集成（H-15）：把看板事件 POST 到配置的 URL。看板工具栏「集成」打开。
 * 可增删订阅、开关启用、看最近投递记录。
 */
interface Webhook { id: number; url: string; events?: string | null; secret?: string | null; enabled: number }
interface Record { id: number; url?: string; event?: string; status?: string; detail?: string; createTime?: string }

const EVENT_OPTIONS = [
  { value: 'todo.created', label: '新建卡片' },
  { value: 'todo.moved', label: '卡片移动' },
  { value: 'todo.updated', label: '卡片编辑' },
  { value: 'todo.commented', label: '卡片评论' },
]

export default function WebhookModal({ http, open, onClose }: {
  http: PluginPageProps['http']; open: boolean; onClose: () => void
}) {
  const [hooks, setHooks] = useState<Webhook[]>([])
  const [records, setRecords] = useState<Record[]>([])
  const [url, setUrl] = useState('')
  const [events, setEvents] = useState<string[]>([])
  const [secret, setSecret] = useState('')
  const [busy, setBusy] = useState(false)

  const load = useCallback(async () => {
    const [h, r] = await Promise.all([
      http.get<Webhook[]>('/api/v1/webhooks').catch(() => [] as Webhook[]),
      http.get<Record[]>('/api/v1/webhook-records').catch(() => [] as Record[]),
    ])
    setHooks(h ?? [])
    setRecords(r ?? [])
  }, [http])

  useEffect(() => { if (open) void load() }, [open, load])

  async function add() {
    if (!/^https?:\/\//.test(url.trim())) {
      message.error('请填写 http(s) URL')
      return
    }
    setBusy(true)
    try {
      await http.post('/api/v1/webhooks', {
        url: url.trim(), events: events.join(',') || null, secret: secret.trim() || null, enabled: true,
      })
      setUrl('')
      setEvents([])
      setSecret('')
      message.success('已添加')
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  async function toggle(row: Webhook, enabled: boolean) {
    try {
      await http.put(`/api/v1/webhooks/${row.id}`, {
        url: row.url, events: row.events, secret: row.secret, enabled,
      })
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function remove(row: Webhook) {
    try {
      await http.del(`/api/v1/webhooks/${row.id}`)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <Modal title="看板集成（Webhook）" open={open} onCancel={onClose} footer={null} width={720} destroyOnHidden>
      <Space orientation="vertical" size={10} style={{ display: 'flex' }}>
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          看板发生这些事件时，向配置的 URL POST JSON（带 `X-hermitix-orbit-Signature` 签名，若填了密钥）。
          事件留空 = 订阅全部。
        </Typography.Text>

        {hooks.map((row) => (
          <Space key={row.id} size={8} style={{ display: 'flex', justifyContent: 'space-between' }}>
            <Space size={8} wrap>
              <Switch size="small" checked={row.enabled !== 0} onChange={(value) => void toggle(row, value)} />
              <Typography.Text style={{ fontSize: 13 }}>{row.url}</Typography.Text>
              {(row.events ? row.events.split(',') : []).map((event) => (
                <Tag key={event} color="geekblue">{event}</Tag>
              ))}
              {!row.events && <Tag>全部事件</Tag>}
            </Space>
            <Popconfirm title="删除该 Webhook？" onConfirm={() => void remove(row)}>
              <Typography.Link type="danger" style={{ fontSize: 12 }}>删除</Typography.Link>
            </Popconfirm>
          </Space>
        ))}

        <Space size={8} wrap style={{ marginTop: 4 }}>
          <Input placeholder="https://..." value={url} onChange={(event) => setUrl(event.target.value)} style={{ width: 280 }} />
          <Select
            mode="multiple" allowClear placeholder="事件（空=全部）" value={events} onChange={setEvents}
            options={EVENT_OPTIONS} style={{ minWidth: 220 }}
          />
          <Input.Password placeholder="签名密钥（可选）" value={secret} onChange={(event) => setSecret(event.target.value)} style={{ width: 180 }} />
          <Button type="primary" icon={<PlusOutlined />} loading={busy} onClick={() => void add()}>添加</Button>
        </Space>

        <Typography.Text strong style={{ marginTop: 8 }}>最近投递</Typography.Text>
        {records.length === 0
          ? <Typography.Text type="secondary" style={{ fontSize: 12 }}>暂无记录</Typography.Text>
          : records.map((row) => (
            <Typography.Text key={row.id} type="secondary" style={{ fontSize: 12 }}>
              <Tag color={row.status === 'SUCCESS' ? 'green' : 'red'}>{row.status}</Tag>
              {row.event} · {row.url} · {row.detail}
              <span style={{ marginLeft: 8 }}>{row.createTime ?? ''}</span>
            </Typography.Text>
          ))}
      </Space>
    </Modal>
  )
}
