import { useCallback, useEffect, useState } from 'react'
import {
  Button, Card, Form, Input, Modal, Popconfirm, Select, Space, Tag, Typography, message,
} from 'antd'
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons'
import { DataTable, MarkdownEditor, MarkdownView, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 项目管理 → **会议**（`/api/v1/meetings`，项目级）：会议管理 + 会议纪要。
 *
 * <p>会议是项目级的（`project_id` + `work_type`）：标题 / 类型 / 议程 / 起止 / 地点 / 链接 / 参会人 / 状态。
 * 每场会议一份**纪要**（Markdown 正文 + 决议 + 行动项）。数据走 `/api/v1/meetings`（宿主自动前缀到当前工作空间）。</p>
 */
interface Meeting {
  id: number
  title: string
  type?: string
  agenda?: string
  startTime?: string
  endTime?: string
  location?: string
  link?: string
  attendees?: string
  status: string
  creator?: string
  updateTime?: string
}

const STATUS_COLOR: Record<string, string> = { PLANNED: 'blue', DONE: 'green', CANCELLED: 'default' }
const STATUS_LABEL: Record<string, string> = { PLANNED: '计划中', DONE: '已完成', CANCELLED: '已取消' }

export default function MeetingView({ http, hasPermission, user }: PluginPageProps) {
  const canManage = hasPermission('meeting:manage')   // 会议纪要（子动作）仍用模块级
  const canCreate = hasPermission('meeting:create')
  const canEdit = hasPermission('meeting:edit')
  const canDelete = hasPermission('meeting:delete')
  const [rows, setRows] = useState<Meeting[]>([])
  const [loading, setLoading] = useState(false)
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<Meeting | null>(null)
  const [form] = Form.useForm()
  const [minutesFor, setMinutesFor] = useState<Meeting | null>(null)
  const [minutes, setMinutes] = useState<{ content?: string; decisions?: string; actionItems?: string }>({})
  const [saving, setSaving] = useState(false)

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<Meeting[]>('/api/v1/meetings')) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])
  useEffect(() => { void load() }, [load])

  function openEditor(row?: Meeting) {
    setEditing(row ?? null)
    form.setFieldsValue(row ?? { title: '', type: '评审', status: 'PLANNED' })
    setOpen(true)
  }

  async function submit() {
    const values = await form.validateFields()
    setSaving(true)
    try {
      if (editing) {
        await http.put(`/api/v1/meetings/${editing.id}`, values)
      } else {
        await http.post('/api/v1/meetings', values)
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

  async function remove(row: Meeting) {
    try {
      await http.del(`/api/v1/meetings/${row.id}`)
      message.success('已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function openMinutes(row: Meeting) {
    setMinutesFor(row)
    try {
      const data = await http.get<{ exists: boolean; content?: string; decisions?: string; actionItems?: string }>(
        `/api/v1/meetings/${row.id}/minutes`)
      setMinutes(data?.exists ? data : {})
    } catch {
      setMinutes({})
    }
  }

  async function saveMinutes() {
    if (!minutesFor) {
      return
    }
    setSaving(true)
    try {
      await http.put(`/api/v1/meetings/${minutesFor.id}/minutes`, minutes)
      message.success('纪要已保存')
      setMinutesFor(null)
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  const columns: DataTableColumn<Meeting>[] = [
    {
      title: '会议', dataIndex: 'title', ellipsis: true,
      render: (value: string, row) => (
        <Space size={8}>
          <Tag color={STATUS_COLOR[row.status]}>{STATUS_LABEL[row.status] ?? row.status}</Tag>
          <Typography.Text strong>{value}</Typography.Text>
        </Space>
      ),
    },
    { title: '类型', dataIndex: 'type', width: 110, render: (value?: string) => value || '—' },
    { title: '开始', dataIndex: 'startTime', width: 170, sortable: true },
    { title: '地点', dataIndex: 'location', width: 140, ellipsis: true, render: (value?: string) => value || '—' },
    { title: '参会人', dataIndex: 'attendees', width: 160, ellipsis: true, render: (value?: string) => value || '—' },
    {
      title: '操作', key: 'actions', width: 190, resizable: false, alwaysShow: true,
      render: (_: unknown, row) => (
        <Space size={2}>
          <Button type="link" size="small" onClick={() => void openMinutes(row)}>纪要</Button>
          {canEdit && <Button type="link" size="small" onClick={() => openEditor(row)}>编辑</Button>}
          {canDelete && (
            <Popconfirm title={`删除「${row.title}」？`} onConfirm={() => void remove(row)}>
              <Button type="link" size="small" danger>删除</Button>
            </Popconfirm>
          )}
        </Space>
      ),
    },
  ]

  return (
    <Card
      size="small"
      title={<PageTitle text="会议" topic="pm.meetings" />}
      extra={(
        <Space>
          {canCreate && <Button type="primary" icon={<PlusOutlined />} onClick={() => openEditor()}>新建会议</Button>}
          <Button icon={<ReloadOutlined />} onClick={() => void load()} loading={loading}>刷新</Button>
        </Space>
      )}
    >
      <DataTable<Meeting>
        tableKey="pm.meetings" user={user} rowKey="id" size="small" columns={columns}
        dataSource={rows} loading={loading} pagination={false}
        search={{ placeholder: '搜索会议标题 / 地点 / 参会人', localFields: ['title', 'location', 'attendees'] }}
      />

      <Modal
        title={editing ? `编辑会议：${editing.title}` : '新建会议'}
        open={open} onCancel={() => setOpen(false)} onOk={() => void submit()}
        confirmLoading={saving} width={720} destroyOnHidden
      >
        <Form form={form} layout="vertical">
          <Form.Item name="title" label="标题" rules={[{ required: true, message: '请输入标题' }]}>
            <Input placeholder="如 迭代评审" />
          </Form.Item>
          <Space size={12} style={{ display: 'flex' }}>
            <Form.Item name="type" label="类型" style={{ width: 160 }}>
              <Select options={[{ value: '评审' }, { value: '站会' }, { value: '复盘' }, { value: '需求' }, { value: '其它' }]} />
            </Form.Item>
            <Form.Item name="status" label="状态" style={{ width: 160 }}>
              <Select options={[
                { value: 'PLANNED', label: '计划中' },
                { value: 'DONE', label: '已完成' },
                { value: 'CANCELLED', label: '已取消' }]} />
            </Form.Item>
            <Form.Item name="location" label="地点" style={{ flex: 1 }}>
              <Input placeholder="会议室 / 线上" />
            </Form.Item>
          </Space>
          <Space size={12} style={{ display: 'flex' }}>
            <Form.Item name="startTime" label="开始时间" style={{ flex: 1 }}>
              <Input placeholder="2026-10-12 14:00" />
            </Form.Item>
            <Form.Item name="endTime" label="结束时间" style={{ flex: 1 }}>
              <Input placeholder="2026-10-12 15:00" />
            </Form.Item>
          </Space>
          <Form.Item name="link" label="线上链接"><Input placeholder="可选" /></Form.Item>
          <Form.Item name="attendees" label="参会人"><Input placeholder="逗号分隔，如 张三,李四" /></Form.Item>
          <Form.Item name="agenda" label="议程" getValueFromEvent={(value: string) => value}><MarkdownEditor /></Form.Item>
        </Form>
      </Modal>

      <Modal
        title={minutesFor ? `会议纪要：${minutesFor.title}` : '会议纪要'}
        open={Boolean(minutesFor)} onCancel={() => setMinutesFor(null)} onOk={() => void saveMinutes()}
        okButtonProps={{ disabled: !canManage }} confirmLoading={saving} width={760} destroyOnHidden
      >
        <Space orientation="vertical" size={10} style={{ display: 'flex' }}>
          <div>
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>纪要正文（Markdown）</Typography.Text>
            {canManage
              ? <MarkdownEditor compact value={minutes.content}
                  onChange={(value) => setMinutes((prev) => ({ ...prev, content: value }))} />
              : <MarkdownView value={minutes.content} />}
          </div>
          <div>
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>决议</Typography.Text>
            {canManage
              ? <MarkdownEditor compact value={minutes.decisions}
                  onChange={(value) => setMinutes((prev) => ({ ...prev, decisions: value }))} />
              : <MarkdownView value={minutes.decisions} />}
          </div>
          <div>
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>行动项</Typography.Text>
            {canManage
              ? <MarkdownEditor compact value={minutes.actionItems}
                  onChange={(value) => setMinutes((prev) => ({ ...prev, actionItems: value }))} />
              : <MarkdownView value={minutes.actionItems} />}
          </div>
        </Space>
      </Modal>
    </Card>
  )
}
