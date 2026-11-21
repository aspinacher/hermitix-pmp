import { useCallback, useEffect, useState } from 'react'
import { Alert, Button, Card, Form, Input, InputNumber, Modal, Popconfirm, Space, message } from 'antd'
import { DataTable, MarkdownEditor, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 部门管理（路由 `/departments`，系统设置下）。
 *
 * <p>`GET/POST/PUT/DELETE /api/v1/departments`（需 `system:department:manage`）。
 * 部门的**作用是给用户表单的「部门」字段提供可选项**——用户表里存的就是**部门名**
 * （`sys_user.department`），因此改名会级联改掉用户上的旧名；部门下还有人时不允许删除。</p>
 */
interface Department {
  id: number
  name: string
  description?: string
  sortOrder?: number
  /** 该部门下的人数（后端按部门名统计） */
  userCount?: number
}

export default function DepartmentList({ http, hasPermission, user }: PluginPageProps) {
  const [rows, setRows] = useState<Department[]>([])
  const [loading, setLoading] = useState(false)
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<Department | null>(null)
  const [saving, setSaving] = useState(false)
  const [form] = Form.useForm()

  const canManage = hasPermission('system:department:manage')

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<Department[]>('/api/v1/departments')) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  useEffect(() => {
    if (!open) return
    if (editing) {
      form.setFieldsValue({
        name: editing.name, description: editing.description, sortOrder: editing.sortOrder ?? 0,
      })
    } else {
      form.resetFields()
    }
  }, [open, editing])

  // S-298：表单填充改在**弹窗打开后**执行（useEffect 时序）——destroyOnHidden 下
  // 「先 setFieldsValue 再 setOpen」打的是未连接的 form 实例（antd 报警）。
  function openCreate() {
    setEditing(null)
    setOpen(true)
  }

  function openEdit(department: Department) {
    setEditing(department)
    setOpen(true)
  }

  async function submit(values: Record<string, unknown>) {
    setSaving(true)
    try {
      if (editing) {
        await http.put(`/api/v1/departments/${editing.id}`, values)
        message.success('部门已更新（用户上的旧部门名已一并改名）')
      } else {
        await http.post('/api/v1/departments', values)
        message.success('部门已创建')
      }
      setOpen(false)
      setEditing(null)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  async function remove(department: Department) {
    try {
      await http.del(`/api/v1/departments/${department.id}`)
      message.success('部门已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  const columns: DataTableColumn<Department>[] = [
    { title: '部门名称', dataIndex: 'name', width: 220, sortable: true },
    { title: '说明', dataIndex: 'description', sortable: true, render: (value?: string) => value || '—' },
    { title: '排序', dataIndex: 'sortOrder', width: 100, sortable: true, render: (value?: number) => value ?? 0 },
    { title: '人数', dataIndex: 'userCount', width: 100, sortable: true, render: (count?: number) => count ?? 0 },
    ...(canManage
      ? [
          {
            title: '操作',
            key: 'actions',
            width: 150,
            render: (_: unknown, department: Department) => (
              <Space size={4}>
                <Button type="link" onClick={() => openEdit(department)}>
                  编辑
                </Button>
                <Popconfirm title="删除该部门？" onConfirm={() => void remove(department)}>
                  <Button type="link" danger>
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
      title={<PageTitle text="部门管理" topic="rbac.departments" />}
      extra={canManage && <Button type="primary" onClick={openCreate}>新建部门</Button>}
    >
      <Alert
        type="info"
        showIcon
        style={{ marginBottom: 16 }}
        message="这里的部门是「用户表单 › 部门」的下拉来源"
        description="用户表里存的是部门名；改名会自动改掉用户上的旧名，部门下还有用户时不能删除。"
      />
      <DataTable
        tableKey="rbac.departments"
        user={user}
        rowKey="id"
        columns={columns}
        dataSource={rows}
        loading={loading}
        pagination={false}
      />

      <Modal
        title={editing ? '编辑部门' : '新建部门'}
        open={open}
        onCancel={() => {
          setOpen(false)
          setEditing(null)
        }}
        confirmLoading={saving}
        onOk={() => form.submit()}
        destroyOnHidden
      >
        <Form form={form} layout="vertical" onFinish={submit}>
          <Form.Item name="name" label="部门名称" rules={[{ required: true, message: '请输入部门名称' }]}>
            <Input id="name" placeholder="如 测试中心" />
          </Form.Item>
          <Form.Item name="sortOrder" label="排序" initialValue={0} tooltip="数字越小越靠前">
            <InputNumber id="sortOrder" style={{ width: 160 }} />
          </Form.Item>
          <Form.Item name="description" label="说明" getValueFromEvent={(value: string) => value}>
            <MarkdownEditor />
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  )
}
