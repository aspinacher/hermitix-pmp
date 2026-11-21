import { useCallback, useEffect, useState } from 'react'
import { AutoComplete, Button, Card, Form, Input, Modal, Popconfirm, Select, Space, Tag, Typography, message } from 'antd'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PageData, PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 用户管理。
 *
 * <p>`GET/POST/PUT/DELETE /api/v1/users`（需 `system:user:manage`）。角色列表从 `GET /api/v1/roles` 拉，
 * 供分配用——该接口由同一插件提供。</p>
 */
interface SysUser {
  id: number
  username: string
  nickname?: string
  email?: string
  phone?: string
  department?: string
  roles?: string[]
  roleNames?: string[]
  /** 是否启用；后端可能用 enabled 或 status 表达 */
  enabled?: boolean
  status?: string
  createTime?: string
}

interface RoleOption {
  id: number
  code: string
  name: string
}

export default function UserList({ http, hasPermission, user }: PluginPageProps) {
  const [rows, setRows] = useState<SysUser[]>([])
  const [roles, setRoles] = useState<RoleOption[]>([])
  const [total, setTotal] = useState(0)
  const [pageNum, setPageNum] = useState(1)
  const [pageSize, setPageSize] = useState(20)
  const [keyword, setKeyword] = useState('')
  const [loading, setLoading] = useState(false)
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<SysUser | null>(null)
  const [saving, setSaving] = useState(false)
  const [form] = Form.useForm()
  /** 正在重置密码的用户（非空即弹出重置弹窗） */
  const [resetUser, setResetUser] = useState<SysUser | null>(null)
  const [resetForm] = Form.useForm()
  const [resetting, setResetting] = useState(false)

  const canManage = hasPermission('system:user:manage')

  /** 部门字典（平台级）：用户表单的部门字段从这里给选项，也允许直接输入未登记的部门名 */
  const [departments, setDepartments] = useState<string[]>([])
  useEffect(() => {
    http.get<{ name: string }[]>('/api/v1/departments/options')
      .then((rows) => setDepartments((rows ?? []).map((row) => row.name)))
      .catch(() => setDepartments([]))
  }, [http])

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const data = await http.get<PageData<SysUser>>('/api/v1/users', {
        pageNum,
        pageSize,
        keyword: keyword || undefined,
      })
      setRows(data.list ?? [])
      setTotal(data.total ?? 0)
    } finally {
      setLoading(false)
    }
  }, [http, pageNum, pageSize, keyword])

  useEffect(() => {
    void load()
  }, [load])

  useEffect(() => {
    http
      .get<RoleOption[] | PageData<RoleOption>>('/api/v1/roles')
      .then((data) => setRoles(Array.isArray(data) ? data : (data?.list ?? [])))
      .catch(() => setRoles([]))
  }, [http])

  useEffect(() => {
    if (!open) return
    if (editing) {
      form.setFieldsValue({
        username: editing.username,
        nickname: editing.nickname,
        email: editing.email,
        phone: editing.phone,
        department: editing.department,
        roles: editing.roles,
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

  function openEdit(user: SysUser) {
    setEditing(user)
    setOpen(true)
  }

  async function submit(values: Record<string, unknown>) {
    setSaving(true)
    try {
      if (editing) {
        // 用户名不可改，且编辑时不提交密码
        const { password, ...rest } = values
        void password
        await http.put(`/api/v1/users/${editing.id}`, { ...rest, username: editing.username })
        message.success('用户已更新')
      } else {
        await http.post('/api/v1/users', values)
        message.success('用户已创建')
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

  async function remove(user: SysUser) {
    try {
      await http.del(`/api/v1/users/${user.id}`)
      message.success('用户已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 管理员直接重置某个用户的密码：后端会把 token_epoch 推到当前时刻，该用户此前登录的会话随即失效。 */
  async function submitReset(values: { password: string }) {
    if (!resetUser) {
      return
    }
    setResetting(true)
    try {
      await http.post(`/api/v1/users/${resetUser.id}/reset-password`, { password: values.password })
      message.success(`已重置「${resetUser.username}」的密码，其已登录会话已失效`)
      setResetUser(null)
      resetForm.resetFields()
    } catch (cause) {
      showError(cause)
    } finally {
      setResetting(false)
    }
  }

  const columns: DataTableColumn<SysUser>[] = [
    {
      title: '用户',
      key: 'user',
      width: 220,
      render: (_, user) => (
        <Space orientation="vertical" size={0}>
          <Typography.Text strong>{user.nickname || user.username}</Typography.Text>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            {user.username}
          </Typography.Text>
        </Space>
      ),
    },
    { title: '邮箱', dataIndex: 'email', sortable: true, width: 200, render: (value?: string) => value || '—' },
    { title: '部门', dataIndex: 'department', sortable: true, width: 140, render: (value?: string) => value || '—' },
    {
      title: '角色',
      key: 'roles',
      width: 240,
      render: (_, user) => {
        const names = user.roleNames ?? user.roles ?? []
        return names.length > 0 ? (
          <Space size={4} wrap>
            {names.map((role) => (
              <Tag key={role} color="blue">
                {role}
              </Tag>
            ))}
          </Space>
        ) : (
          <Typography.Text type="secondary">未分配</Typography.Text>
        )
      },
    },
    {
      title: '状态',
      key: 'status',
      width: 100,
      render: (_, user) => {
        const enabled = user.enabled ?? user.status !== 'DISABLED'
        return <Tag color={enabled ? 'green' : 'default'}>{enabled ? '启用' : '停用'}</Tag>
      },
    },
    { title: '创建时间', dataIndex: 'createTime', sortable: true, width: 180, render: (value?: string) => value ?? '—' },
    ...(canManage
      ? [
          {
            title: '操作',
            key: 'actions',
            width: 220,
            render: (_: unknown, user: SysUser) => (
              <Space size={4}>
                <Button type="link" onClick={() => openEdit(user)}>
                  编辑
                </Button>
                <Button
                  type="link"
                  onClick={() => {
                    resetForm.resetFields()
                    setResetUser(user)
                  }}
                >
                  重置密码
                </Button>
                <Popconfirm title="删除该用户？" onConfirm={() => void remove(user)}>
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
      title={<PageTitle text="用户管理" topic="rbac.list" />}
      extra={
        <Space>
          <Input.Search
            placeholder="按用户名 / 昵称搜索"
            allowClear
            style={{ width: 240 }}
            onSearch={(value) => {
              setPageNum(1)
              setKeyword(value.trim())
            }}
          />
          {canManage && (
            <Button type="primary" onClick={openCreate}>
              新建用户
            </Button>
          )}
        </Space>
      }
    >
      <DataTable tableKey="rbac.users" user={user}
        rowKey="id"
        columns={columns}
        dataSource={rows}
        loading={loading}
        pagination={{
          current: pageNum,
          pageSize,
          total,
          showSizeChanger: true,
          showTotal: (count) => `共 ${count} 条`,
          onChange: (page, size) => {
            setPageNum(page)
            setPageSize(size)
          },
        }}
      />

      <Modal
        title={editing ? '编辑用户' : '新建用户'}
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
          <Form.Item
            name="username"
            label="用户名"
            rules={editing ? [] : [{ required: true, message: '请输入用户名' }]}
          >
            <Input id="username" disabled={!!editing} />
          </Form.Item>
          {!editing && (
            <Form.Item
              name="password"
              label="初始密码"
              rules={[
                { required: true, message: '请输入初始密码' },
                { min: 6, max: 64, message: '密码长度需在 6~64 个字符之间' },
              ]}
            >
              <Input.Password id="password" autoComplete="new-password" />
            </Form.Item>
          )}
          <Form.Item name="nickname" label="昵称">
            <Input id="nickname" />
          </Form.Item>
          <Form.Item name="email" label="邮箱" rules={[{ type: 'email', message: '邮箱格式不正确' }]}>
            <Input id="email" />
          </Form.Item>
          <Form.Item name="department" label="部门">
            <AutoComplete
              id="department"
              allowClear
              placeholder="输入或从部门字典选择"
              options={departments.map((name) => ({ value: name }))}
            />
          </Form.Item>
          <Form.Item name="roles" label="角色">
            <Select
              id="roles"
              mode="multiple"
              allowClear
              placeholder="选择角色"
              options={roles.map((role) => ({ value: role.code, label: role.name }))}
            />
          </Form.Item>
        </Form>
      </Modal>

      <Modal
        title={resetUser ? `重置「${resetUser.username}」的密码` : '重置密码'}
        open={!!resetUser}
        onCancel={() => {
          setResetUser(null)
          resetForm.resetFields()
        }}
        confirmLoading={resetting}
        onOk={() => resetForm.submit()}
        okText="重置"
        destroyOnHidden
      >
        <Form form={resetForm} layout="vertical" onFinish={submitReset}>
          <Form.Item
            name="password"
            label="新密码"
            rules={[
              { required: true, message: '请输入新密码' },
              { min: 6, max: 64, message: '密码长度需在 6~64 个字符之间' },
            ]}
          >
            <Input.Password autoComplete="new-password" />
          </Form.Item>
        </Form>
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          重置后该用户此前登录的会话立即失效，需用新密码重新登录。
        </Typography.Text>
      </Modal>
    </Card>
  )
}
