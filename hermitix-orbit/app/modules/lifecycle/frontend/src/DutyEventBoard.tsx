import { useCallback, useEffect, useState } from 'react'
import {
  Button, Card, DatePicker, Form, Input, Modal, Popconfirm, Select, Space, Table, Tag,
  Typography, message,
} from 'antd'
import { PlusOutlined } from '@ant-design/icons'
import type { Dayjs } from 'dayjs'
import dayjs from 'dayjs'
import { PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/** 值班行（duty.list）。 */
interface Duty {
  id: number
  member: string
  contact?: string
  startDate?: string
  endDate?: string
  createTime?: string
}

/** 事件行（event.list）：列表不带 respondMinutes，由前端按 foundAt/respondedAt 现算（口径同详情接口）。 */
interface EventRow {
  id: number
  code: string
  title: string
  level: string
  status: string
  foundAt?: string
  respondedAt?: string
  resolvedAt?: string
  dutyMember?: string
  rootCause?: string
  alertRef?: string
  respondMinutes?: number | null
}

// Tag 预设语义色（antd 枚举，不写死色值）
const LEVEL_META: Record<string, string> = { P1: 'red', P2: 'orange', P3: 'blue', P4: 'default' }
const EVENT_STATUS_META: Record<string, string> = { FOUND: 'red', RESPONDING: 'blue', RESOLVED: 'green', REVIEWED: 'default' }
const EVENT_STATUS_LABEL: Record<string, string> = { FOUND: '已发现', RESPONDING: '响应中', RESOLVED: '已解决', REVIEWED: '已复盘' }

/** 响应时长（分钟）：详情接口回 computed 值，列表行前端按时间戳现算。 */
function respondMinutesOf(row: EventRow): number | null {
  if (typeof row.respondMinutes === 'number') {
    return row.respondMinutes
  }
  if (row.foundAt && row.respondedAt) {
    return dayjs(row.respondedAt).diff(dayjs(row.foundAt), 'minute')
  }
  return null
}

/**
 * 值班与事件（dutyevent.board，LC-08）：值班排班 + 事件登记与三步流转（响应→解决→复盘）。
 *
 * <p>解决必填根因摘要：前端 Modal 强制输入 + 后端 1001 兜底（设计册 §三）。
 * 流转由后端状态机守卫（前态不对即拒），按钮按当前状态禁用。</p>
 */
export default function DutyEventBoard({ http }: PluginPageProps) {
  return (
    <Card title={<PageTitle text="值班与事件" topic="dutyevent.board" />}>
      <DutyPanel http={http} />
      <div style={{ marginTop: 24 }}>
        <EventPanel http={http} />
      </div>
    </Card>
  )
}

// ── 值班区：排班登记 ─────────────────────────────────────────────────

function DutyPanel({ http }: { http: PluginPageProps['http'] }) {
  const [rows, setRows] = useState<Duty[]>([])
  const [loading, setLoading] = useState(false)
  const [creating, setCreating] = useState(false)
  const [form] = Form.useForm()

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<Duty[]>('/api/v1/duties').catch(() => [] as Duty[])) ?? [])
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  async function createDuty(values: { member: string; contact?: string; range?: [Dayjs, Dayjs] }) {
    try {
      await http.post('/api/v1/duties', {
        member: values.member.trim(),
        contact: values.contact || null,
        startDate: values.range?.[0]?.format('YYYY-MM-DD'),
        endDate: values.range?.[1]?.format('YYYY-MM-DD'),
      })
      message.success('排班已登记')
      setCreating(false)
      form.resetFields()
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <>
      <Space style={{ marginBottom: 12, width: '100%', justifyContent: 'space-between' }}>
        <Typography.Title level={5} style={{ margin: 0 }}>值班排班</Typography.Title>
        <Button type="primary" icon={<PlusOutlined />} onClick={() => { form.resetFields(); setCreating(true) }}>
          排班
        </Button>
      </Space>
      <Table
        size="small"
        rowKey="id"
        loading={loading}
        dataSource={rows}
        pagination={false}
        locale={{ emptyText: '还没有排班记录' }}
        columns={[
          { title: '值班人', dataIndex: 'member', width: 140 },
          { title: '联系方式', dataIndex: 'contact', width: 180, render: (value?: string) => value || '—' },
          { title: '起止日期', key: 'range',
            render: (_, row) => `${row.startDate ?? '—'} ~ ${row.endDate ?? '—'}` },
          { title: '登记时间', dataIndex: 'createTime', render: (value?: string) => value || '—' },
        ]}
      />

      <Modal title="登记排班" open={creating} onCancel={() => setCreating(false)} onOk={() => form.submit()} destroyOnHidden>
        <Form form={form} layout="vertical" onFinish={createDuty}>
          <Form.Item name="member" label="值班人" rules={[{ required: true, message: '请输入值班人' }]}>
            <Input placeholder="如 张三" />
          </Form.Item>
          <Form.Item name="contact" label="联系方式">
            <Input placeholder="电话 / 邮箱（可选，出事时找得到人）" />
          </Form.Item>
          <Form.Item name="range" label="值班起止">
            <DatePicker.RangePicker style={{ width: '100%' }} />
          </Form.Item>
        </Form>
      </Modal>
    </>
  )
}

// ── 事件区：登记 + 三步流转 ──────────────────────────────────────────

function EventPanel({ http }: { http: PluginPageProps['http'] }) {
  const [rows, setRows] = useState<EventRow[]>([])
  const [loading, setLoading] = useState(false)
  const [creating, setCreating] = useState(false)
  const [resolving, setResolving] = useState<EventRow | null>(null)
  const [form] = Form.useForm()
  const [resolveForm] = Form.useForm()

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<EventRow[]>('/api/v1/events').catch(() => [] as EventRow[])) ?? [])
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  async function createEvent(values: { title: string; level: string; dutyMember?: string; alertRef?: string }) {
    try {
      await http.post('/api/v1/events', {
        title: values.title.trim(),
        level: values.level,
        dutyMember: values.dutyMember || null,
        alertRef: values.alertRef || null,
      })
      message.success('事件已登记')
      setCreating(false)
      form.resetFields()
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 直接流转：响应（FOUND→RESPONDING）与复盘（RESOLVED→REVIEWED）。流转回整行，就地更新。 */
  async function transition(row: EventRow, action: 'RESPOND' | 'REVIEW') {
    try {
      const updated = await http.post<EventRow>(`/api/v1/events/${row.id}/transition`, { action })
      setRows((prev) => prev.map((item) => (item.id === row.id ? { ...item, ...updated } : item)))
      message.success(action === 'RESPOND' ? '事件已响应' : '事件已完成复盘')
    } catch (cause) {
      showError(cause)
    }
  }

  /** 解决：rootCause 必填（与后端 1001 双保险，前端先拦一道）。 */
  async function resolveEvent(values: { rootCause: string }) {
    if (!resolving) {
      return
    }
    if (!values.rootCause.trim()) {
      message.warning('解决事件必须填写根因摘要')
      return
    }
    try {
      const updated = await http.post<EventRow>(`/api/v1/events/${resolving.id}/transition`, {
        action: 'RESOLVE',
        rootCause: values.rootCause.trim(),
      })
      setRows((prev) => prev.map((item) => (item.id === resolving.id ? { ...item, ...updated } : item)))
      message.success('事件已解决')
      setResolving(null)
      resolveForm.resetFields()
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <>
      <Space style={{ marginBottom: 12, width: '100%', justifyContent: 'space-between' }}>
        <Typography.Title level={5} style={{ margin: 0 }}>运维事件</Typography.Title>
        <Button type="primary" icon={<PlusOutlined />} onClick={() => { form.resetFields(); setCreating(true) }}>
          登记事件
        </Button>
      </Space>
      <Table
        size="small"
        rowKey="id"
        loading={loading}
        dataSource={rows}
        pagination={false}
        locale={{ emptyText: '还没有事件记录' }}
        columns={[
          { title: '编号', dataIndex: 'code', width: 90 },
          {
            title: '标题', dataIndex: 'title',
            render: (value: string, row) => (
              <Space orientation="vertical" size={0}>
                <Typography.Text>{value}</Typography.Text>
                {row.rootCause ? (
                  <Typography.Text type="secondary" style={{ fontSize: 12 }} ellipsis>
                    根因：{row.rootCause}
                  </Typography.Text>
                ) : null}
              </Space>
            ),
          },
          { title: '级别', dataIndex: 'level', width: 80, render: (value: string) => (
            <Tag color={LEVEL_META[value] ?? 'default'}>{value}</Tag>
          ) },
          { title: '状态', dataIndex: 'status', width: 100, render: (value: string) => (
            <Tag color={EVENT_STATUS_META[value] ?? 'default'}>{EVENT_STATUS_LABEL[value] ?? value}</Tag>
          ) },
          { title: '响应时长', key: 'respondMinutes', width: 100,
            render: (_, row) => {
              const minutes = respondMinutesOf(row)
              return minutes == null ? '—' : `${minutes} 分钟`
            } },
          { title: '值班人', dataIndex: 'dutyMember', width: 110, render: (value?: string) => value || '—' },
          {
            title: '流转', key: 'actions', width: 180,
            render: (_, row) => (
              <Space size={0}>
                <Button type="link" size="small" disabled={row.status !== 'FOUND'}
                  onClick={() => void transition(row, 'RESPOND')}>
                  响应
                </Button>
                <Button type="link" size="small" disabled={row.status !== 'RESPONDING'}
                  onClick={() => { resolveForm.resetFields(); setResolving(row) }}>
                  解决
                </Button>
                <Popconfirm title="确认完成复盘？（终态）" onConfirm={() => void transition(row, 'REVIEW')}>
                  <Button type="link" size="small" disabled={row.status !== 'RESOLVED'}>复盘</Button>
                </Popconfirm>
              </Space>
            ),
          },
        ]}
      />

      <Modal title="登记事件" open={creating} onCancel={() => setCreating(false)} onOk={() => form.submit()} destroyOnHidden>
        <Form form={form} layout="vertical" onFinish={createEvent} initialValues={{ level: 'P3' }}>
          <Form.Item name="title" label="事件标题" rules={[{ required: true, message: '请输入事件标题' }]}>
            <Input.TextArea rows={2} placeholder="发生了什么（如：支付回调大面积超时）" />
          </Form.Item>
          <Form.Item name="level" label="级别" rules={[{ required: true, message: '请选择级别' }]}>
            <Select options={[
              { value: 'P1', label: 'P1（重大）' },
              { value: 'P2', label: 'P2（严重）' },
              { value: 'P3', label: 'P3（一般）' },
              { value: 'P4', label: 'P4（轻微）' },
            ]} />
          </Form.Item>
          <Form.Item name="dutyMember" label="值班人">
            <Input placeholder="当值的人（可选）" />
          </Form.Item>
          <Form.Item name="alertRef" label="告警编号">
            <Input placeholder="关联的告警单号（可选）" />
          </Form.Item>
        </Form>
      </Modal>

      <Modal
        title={resolving ? `解决事件 ${resolving.code}` : '解决事件'}
        open={resolving !== null}
        onCancel={() => setResolving(null)}
        onOk={() => resolveForm.submit()}
        destroyOnHidden
      >
        <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
          解决必填根因摘要（前端强制 + 后端 1001 双保险）——复盘时有据可查。
        </Typography.Paragraph>
        <Form form={resolveForm} layout="vertical" onFinish={resolveEvent}>
          <Form.Item name="rootCause" label="根因摘要" rules={[{ required: true, message: '解决事件必须填写根因摘要' }]}>
            <Input.TextArea rows={2} placeholder="根本原因是什么（如：连接池耗尽未告警）" />
          </Form.Item>
        </Form>
      </Modal>
    </>
  )
}
