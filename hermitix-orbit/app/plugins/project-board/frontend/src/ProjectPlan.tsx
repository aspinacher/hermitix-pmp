import { useCallback, useEffect, useState } from 'react'
import { Button, Card, DatePicker, Form, Input, Modal, Popconfirm, Select, Space, Tag, Typography, message } from 'antd'
import { PlusOutlined } from '@ant-design/icons'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn, PluginPageProps } from '@hermitix-orbit/plugin-ui'
import dayjs from 'dayjs'

/**
 * 项目管理 › **计划**（`/pm` 页签之一，路由 key `pm.plan`）：项目排期的**关键节点（里程碑）**。
 *
 * <p>里程碑 = 名称 / 截止日 / 状态（计划中 · 已达成 · 已逾期）/ 负责人 / 说明，项目 × 工作类型级。
 * 增删改需 `project:configure`（与阶段/看板配置同权限）。</p>
 */
interface Milestone {
  id: number; name: string; status: string; dueDate?: string | null
  owner?: string | null; description?: string | null; updateTime?: string
}

const STATUS: Record<string, { label: string; color: string }> = {
  PLANNED: { label: '计划中', color: 'blue' },
  REACHED: { label: '已达成', color: 'green' },
  MISSED: { label: '已逾期', color: 'red' },
}

export default function ProjectPlan({ http, hasPermission, user }: PluginPageProps) {
  const canManage = hasPermission('project:configure')
  const [rows, setRows] = useState<Milestone[]>([])
  const [loading, setLoading] = useState(false)
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<Milestone | null>(null)
  const [saving, setSaving] = useState(false)
  const [form] = Form.useForm()

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<Milestone[]>('/api/v1/milestones').catch(() => [])) ?? [])
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  function openCreate() {
    form.resetFields()
    setEditing(null)
    setOpen(true)
  }
  function openEdit(row: Milestone) {
    form.resetFields()
    form.setFieldsValue({ ...row, dueDate: row.dueDate ? dayjs(row.dueDate) : undefined })
    setEditing(row)
    setOpen(true)
  }
  async function submit(values: Record<string, unknown>) {
    setSaving(true)
    try {
      const payload = { ...values, dueDate: values.dueDate ? dayjs(values.dueDate as dayjs.Dayjs).format('YYYY-MM-DD') : null }
      if (editing) {
        await http.put(`/api/v1/milestones/${editing.id}`, payload)
      } else {
        await http.post('/api/v1/milestones', payload)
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

  const columns: DataTableColumn<Milestone>[] = [
    { title: '里程碑', dataIndex: 'name', sortable: true },
    { title: '截止日', dataIndex: 'dueDate', width: 140, sortable: true, render: (value?: string) => value || '—' },
    {
      title: '状态', dataIndex: 'status', width: 110, sortable: true,
      render: (value: string) => <Tag color={(STATUS[value] ?? {}).color}>{(STATUS[value] ?? {}).label ?? value}</Tag>,
    },
    { title: '负责人', dataIndex: 'owner', width: 130, render: (value?: string) => value || '—' },
    { title: '说明', dataIndex: 'description', render: (value?: string) => value || '—' },
    ...(canManage ? [{
      title: '操作', key: 'actions', width: 130, fixed: 'right' as const, alwaysShow: true, resizable: false,
      render: (_: unknown, row: Milestone) => (
        <Space size={4}>
          <Button type="link" onClick={() => openEdit(row)}>编辑</Button>
          <Popconfirm title="删除该里程碑？" onConfirm={async () => {
            try {
              await http.del(`/api/v1/milestones/${row.id}`)
              await load()
            } catch (cause) {
              showError(cause)
            }
          }}>
            <Button type="link" danger>删除</Button>
          </Popconfirm>
        </Space>
      ),
    }] : []),
  ]

  return (
    <Card
      size="small"
      title={<PageTitle text="计划" topic="pm.plan" />}
      extra={canManage && <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>新建里程碑</Button>}
    >
      <Typography.Text type="secondary" style={{ display: 'block', marginBottom: 8, fontSize: 12 }}>
        项目排期的**关键节点（里程碑）**：名称 / 截止日 / 状态 / 负责人。
      </Typography.Text>
      <DataTable tableKey="pm.milestones" user={user} rowKey="id" size="small" columns={columns}
        dataSource={rows} loading={loading} pagination={false} />

      <Modal
        title={editing ? '编辑里程碑' : '新建里程碑'} open={open} onCancel={() => setOpen(false)}
        confirmLoading={saving} onOk={() => form.submit()} destroyOnHidden
      >
        <Form form={form} layout="vertical" onFinish={submit}>
          <Form.Item name="name" label="名称" rules={[{ required: true, message: '请输入名称' }]}>
            <Input placeholder="如 系统测试完成" />
          </Form.Item>
          <Space size={10}>
            <Form.Item name="dueDate" label="截止日">
              <DatePicker />
            </Form.Item>
            <Form.Item name="status" label="状态" initialValue="PLANNED">
              <Select style={{ width: 140 }}
                options={[{ value: 'PLANNED', label: '计划中' }, { value: 'REACHED', label: '已达成' }, { value: 'MISSED', label: '已逾期' }]} />
            </Form.Item>
          </Space>
          <Form.Item name="owner" label="负责人">
            <Input placeholder="用户名（可留空）" />
          </Form.Item>
          <Form.Item name="description" label="说明">
            <Input.TextArea rows={2} />
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  )
}
