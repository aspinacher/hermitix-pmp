import { useCallback, useEffect, useMemo, useState } from 'react'
import { Alert, Button, Card, Form, Input, Modal, Popconfirm, Space, Tag, Tree, Typography, message } from 'antd'
import { DataTable, MarkdownEditor, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 角色与权限管理。
 *
 * <p>`GET/POST/PUT/DELETE /api/v1/roles` + `GET /api/v1/permissions`（权限树）+
 * `POST /api/v1/roles/{id}/permissions`（分配权限）。</p>
 *
 * <p>**内置角色（builtin）不可删除、也不允许改权限**——它们由插件清单的 `roleGrants` 声明，
 * 改了会在下次同步时被覆盖，所以界面上直接禁掉，避免给人「改了但其实没用」的错觉。</p>
 */
interface Role {
  id: number
  code: string
  name: string
  description?: string
  /** 内置角色：由插件清单声明，不可删改 */
  builtin?: boolean
  permissionCodes?: string[]
  userCount?: number
}

interface PermissionNode {
  code: string
  name: string
  children?: PermissionNode[]
}

/** antd Tree 的节点形状 */
interface PermissionTreeNode {
  key: string
  title: string
  children?: PermissionTreeNode[]
}

/** 后端权限树 → antd Tree 的 treeData */
function toTreeData(nodes: PermissionNode[]): PermissionTreeNode[] {
  return nodes.map((node) => ({
    key: node.code,
    title: node.name,
    children: node.children ? toTreeData(node.children) : undefined,
  }))
}

export default function RoleList({ http, hasPermission, user }: PluginPageProps) {
  const [rows, setRows] = useState<Role[]>([])
  const [permissions, setPermissions] = useState<PermissionNode[]>([])
  const [loading, setLoading] = useState(false)
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<Role | null>(null)
  const [saving, setSaving] = useState(false)
  const [assigning, setAssigning] = useState<Role | null>(null)
  const [checked, setChecked] = useState<string[]>([])
  const [savingPermissions, setSavingPermissions] = useState(false)
  const [form] = Form.useForm()

  const canManage = hasPermission('system:role:manage')

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const data = await http.get<Role[] | { list: Role[] }>('/api/v1/roles')
      setRows(Array.isArray(data) ? data : (data?.list ?? []))
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => {
    void load()
    http
      .get<PermissionNode[]>('/api/v1/permissions')
      .then((data) => setPermissions(data ?? []))
      .catch(() => setPermissions([]))
  }, [http, load])

  /** 权限树 → antd Tree 的 treeData */
  const treeData = useMemo(() => toTreeData(permissions), [permissions])

  useEffect(() => {
    if (!open) return
    if (editing) {
      form.setFieldsValue({ code: editing.code, name: editing.name, description: editing.description })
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

  function openEdit(role: Role) {
    setEditing(role)
    setOpen(true)
  }

  async function submit(values: Record<string, unknown>) {
    setSaving(true)
    try {
      if (editing) {
        await http.put(`/api/v1/roles/${editing.id}`, values)
        message.success('角色已更新')
      } else {
        await http.post('/api/v1/roles', values)
        message.success('角色已创建')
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

  async function remove(role: Role) {
    try {
      await http.del(`/api/v1/roles/${role.id}`)
      message.success('角色已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  function openAssign(role: Role) {
    setChecked(role.permissionCodes ?? [])
    setAssigning(role)
  }

  async function saveAssign() {
    if (!assigning) {
      return
    }
    setSavingPermissions(true)
    try {
      // 权限树是三级（模块→资源→操作）；分组节点是**合成键**（module:/res:），只保存真实权限码
      const permissionCodes = checked.filter((code) => !code.startsWith('module:') && !code.startsWith('res:'))
      await http.post(`/api/v1/roles/${assigning.id}/permissions`, { permissionCodes })
      message.success('权限已保存')
      setAssigning(null)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSavingPermissions(false)
    }
  }
  const columns: DataTableColumn<Role>[] = [
    {
      title: '角色',
      key: 'role',
      render: (_, role) => (
        <Space orientation="vertical" size={0}>
          <Space size={4}>
            <Typography.Text strong>{role.name}</Typography.Text>
            {role.builtin && <Tag>内置</Tag>}
          </Space>
          <Typography.Text type="secondary" style={{ fontSize: 12 }} code>
            {role.code}
          </Typography.Text>
        </Space>
      ),
    },
    { title: '说明', dataIndex: 'description', sortable: true, render: (value?: string) => value || '—' },
    {
      title: '权限点',
      key: 'permissions',
      width: 110,
      render: (_, role) => role.permissionCodes?.length ?? 0,
    },
    { title: '用户数', dataIndex: 'userCount', sortable: true, width: 100, render: (count?: number) => count ?? '—' },
    ...(canManage
      ? [
          {
            title: '操作',
            key: 'actions',
            width: 220,
            render: (_: unknown, role: Role) => (
              <Space size={4}>
                <Button type="link" disabled={role.builtin} onClick={() => openAssign(role)}>
                  分配权限
                </Button>
                <Button type="link" disabled={role.builtin} onClick={() => openEdit(role)}>
                  编辑
                </Button>
                <Popconfirm
                  title="删除该角色？"
                  disabled={role.builtin}
                  onConfirm={() => void remove(role)}
                >
                  <Button type="link" danger disabled={role.builtin}>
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
      title={<PageTitle text="角色管理" topic="rbac.roles" />}
      extra={
        canManage && (
          <Button type="primary" onClick={openCreate}>
            新建角色
          </Button>
        )
      }
    >
      {rows.some((role) => role.builtin) && (
        <Alert
          type="info"
          showIcon
          style={{ marginBottom: 16 }}
          message="内置角色由插件清单声明"
          description="ADMIN / VIEWER 的权限随插件同步，因此不允许在界面上修改；自定义角色不受影响。"
        />
      )}
      <DataTable tableKey="rbac.roles" user={user} rowKey="id" columns={columns} dataSource={rows} loading={loading} pagination={false} />

      <Modal
        title={editing ? '编辑角色' : '新建角色'}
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
            name="code"
            label="角色编码"
            rules={[
              { required: true, message: '请输入角色编码' },
              { pattern: /^[A-Z][A-Z0-9_]*$/, message: '大写字母开头，可含数字与下划线' },
            ]}
          >
            <Input id="code" disabled={!!editing} placeholder="如 QA_LEAD" />
          </Form.Item>
          <Form.Item name="name" label="角色名称" rules={[{ required: true, message: '请输入角色名称' }]}>
            <Input id="name" />
          </Form.Item>
          <Form.Item name="description" label="说明" getValueFromEvent={(value: string) => value}>
            <MarkdownEditor />
          </Form.Item>
        </Form>
      </Modal>

      <Modal
        title={assigning ? `分配权限：${assigning.name}` : '分配权限'}
        open={assigning !== null}
        onCancel={() => setAssigning(null)}
        confirmLoading={savingPermissions}
        onOk={() => void saveAssign()}
        width={560}
        destroyOnHidden
      >
        <Tree
          checkable
          selectable={false}
          defaultExpandAll
          treeData={treeData}
          checkedKeys={checked}
          onCheck={(keys) => setChecked((Array.isArray(keys) ? keys : keys.checked).map(String))}
        />
      </Modal>
    </Card>
  )
}
