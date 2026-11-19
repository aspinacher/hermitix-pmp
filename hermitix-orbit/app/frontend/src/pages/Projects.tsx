import { useCallback, useEffect, useMemo, useState } from 'react'
import {
  Alert, Button, Card, Col, Empty, Form, Input, List, Modal, Pagination, Popconfirm, Row, Select, Space, Tag, Tree, Typography, message } from 'antd'
import { DataTable, MarkdownEditor, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import { DeleteOutlined, EditOutlined, PlusOutlined, TeamOutlined } from '@ant-design/icons'
import type { DataNode } from 'antd/es/tree'
import { useNavigate } from 'react-router-dom'
import { http } from '../api/http'
import { useAuth } from '../auth/AuthContext'
import { useProject } from '../project/ProjectContext'
import type { MyProject, PageData, SutSystem } from '../api/types'

const PAGE_SIZE = 20

/**
 * 项目角色（内核 `sys_project_role`）：**项目范围**的角色，可挂项目级权限点。
 *
 * <p>早先这条是基础配置里的字符串（没有权限点、与系统角色各自为政）；现在是真角色——
 * 见 `docs/02_架构重构方案.md` 工作 A-5。成员分配与权限点都在「项目角色」弹窗里维护。</p>
 */
interface ProjectRole {
  id: number
  code: string
  name: string
  description?: string
  /** 内置角色：不可删除 */
  builtin?: boolean
  permissionCodes?: string[]
  /** 有多少成员在用这个角色（删除前能看到） */
  memberCount?: number
}

/** 权限点树节点（`GET /api/v1/permissions`）：带作用域，只有 PROJECT 级的能挂到项目角色 */
interface PermissionNode {
  code: string
  name: string
  scope?: string
  children?: PermissionNode[]
}

/** 项目角色弹窗只会用到**项目级**权限点，这里按 scope 过滤出一棵树 */
function projectTreeData(nodes: PermissionNode[]): DataNode[] {
  const result: DataNode[] = []
  for (const node of nodes) {
    const children = projectTreeData(node.children ?? [])
    const isLeaf = (node.children ?? []).length === 0
    if (isLeaf && node.scope === 'PLATFORM') {
      continue
    }
    if (!isLeaf && children.length === 0) {
      continue
    }
    result.push({ key: node.code, title: node.name, children: children.length > 0 ? children : undefined })
  }
  return result
}

interface ProjectMember {
  userId: number
  username?: string
  nickname?: string
  projectRole: string
}

interface UserOption {
  id: number
  username: string
  nickname?: string
}

/**
 * 项目（工作空间）页。
 *
 * <p><b>为「系统过千、项目过万」设计</b>：左侧是被测系统的**搜索 + 分页**列表（每行带项目数），
 * 右侧是所选系统下的项目**表格**（服务端分页 + 关键词搜索）。两侧都只取当前页，不一次性加载。</p>
 */
export default function Projects() {
  const { current, setProject } = useProject()
  const { isAdmin } = useAuth()
  const navigate = useNavigate()

  // ---- 左：被测系统（搜索 + 分页） ----
  const [systems, setSystems] = useState<SutSystem[]>([])
  const [systemTotal, setSystemTotal] = useState(0)
  const [systemPage, setSystemPage] = useState(1)
  const [systemKeyword, setSystemKeyword] = useState('')
  const [systemsLoading, setSystemsLoading] = useState(false)
  /** null = 全部系统 */
  const [systemId, setSystemId] = useState<number | null>(current?.systemId ?? null)

  // ---- 右：项目（服务端分页 + 搜索） ----
  const [projects, setProjects] = useState<MyProject[]>([])
  const [projectTotal, setProjectTotal] = useState(0)
  const [projectPage, setProjectPage] = useState(1)
  const [projectKeyword, setProjectKeyword] = useState('')
  const [projectsLoading, setProjectsLoading] = useState(false)

  const [projectOpen, setProjectOpen] = useState(false)
  const [systemOpen, setSystemOpen] = useState(false)
  const [saving, setSaving] = useState(false)
  /** 正在编辑的对象；非空表示弹窗处于「编辑」而非「新建」态 */
  const [editingSystem, setEditingSystem] = useState<SutSystem | null>(null)
  const [editingProject, setEditingProject] = useState<MyProject | null>(null)

  /** 项目级对象存储：正在配置的项目 + 表单 + 生效值（作占位提示，留空即沿用全局） */
  const [storageProject, setStorageProject] = useState<MyProject | null>(null)
  const [storageForm] = Form.useForm()
  const [storageSaving, setStorageSaving] = useState(false)
  const [storageSecretSet, setStorageSecretSet] = useState(false)
  const [storageEffective, setStorageEffective] = useState<Record<string, string>>({})
  const [projectForm] = Form.useForm()
  const [systemForm] = Form.useForm()

  // ---- 项目成员 ----
  const [membersProject, setMembersProject] = useState<MyProject | null>(null)
  const [members, setMembers] = useState<ProjectMember[]>([])
  const [membersLoading, setMembersLoading] = useState(false)
  const [userOptions, setUserOptions] = useState<UserOption[]>([])
  const [newMember, setNewMember] = useState<{ userId?: number; projectRole?: string }>({ projectRole: 'CONTRIBUTOR' })
  /** 项目角色（内核 `sys_project_role`）：成员分配的下拉与「项目角色」弹窗都用它 */
  const [projectRoles, setProjectRoles] = useState<ProjectRole[]>([])
  /** 权限点树（`GET /api/v1/permissions`）：项目角色授权用，只取项目级的 */
  const [permissions, setPermissions] = useState<PermissionNode[]>([])
  /** 项目角色管理弹窗（仅平台管理员） */
  const [rolesOpen, setRolesOpen] = useState(false)
  const [rolesLoading, setRolesLoading] = useState(false)
  /** 正在分配权限的角色 */
  const [assigningRole, setAssigningRole] = useState<ProjectRole | null>(null)
  const [assignChecked, setAssignChecked] = useState<string[]>([])
  const [assignSaving, setAssignSaving] = useState(false)
  /** 新建 / 编辑项目角色 */
  const [roleFormOpen, setRoleFormOpen] = useState(false)
  const [editingRole, setEditingRole] = useState<ProjectRole | null>(null)
  const [roleForm] = Form.useForm()

  const loadSystems = useCallback(async () => {
    setSystemsLoading(true)
    try {
      const page = await http.get<PageData<SutSystem>>('/api/v1/systems', {
        pageNum: systemPage,
        pageSize: PAGE_SIZE,
        keyword: systemKeyword || undefined,
      })
      setSystems(page.list ?? [])
      setSystemTotal(page.total ?? 0)
    } finally {
      setSystemsLoading(false)
    }
  }, [systemPage, systemKeyword])

  const loadProjects = useCallback(async () => {
    setProjectsLoading(true)
    try {
      const page = await http.get<PageData<MyProject>>('/api/v1/projects', {
        pageNum: projectPage,
        pageSize: PAGE_SIZE,
        keyword: projectKeyword || undefined,
        systemId: systemId || undefined,
      })
      setProjects(page.list ?? [])
      setProjectTotal(page.total ?? 0)
    } finally {
      setProjectsLoading(false)
    }
  }, [projectPage, projectKeyword, systemId])

  // S-298：表单填充改在**弹窗打开后**执行（useEffect 时序 = afterOpen 的等效物）——
  // destroyOnHidden 关闭即卸载 Form，「先 setFieldsValue 再 setOpen」打的是未连接的 form 实例。
  useEffect(() => {
    if (!systemOpen) return
    if (editingSystem) {
      systemForm.setFieldsValue({ name: editingSystem.name, code: editingSystem.code, description: editingSystem.description })
    } else {
      systemForm.resetFields()
    }
  }, [systemOpen, editingSystem])

  useEffect(() => {
    if (!projectOpen) return
    if (editingProject) {
      projectForm.setFieldsValue({ name: editingProject.name, slug: editingProject.slug, visibility: editingProject.visibility })
    } else {
      projectForm.resetFields()
    }
  }, [projectOpen, editingProject])

  useEffect(() => {
    if (!roleFormOpen) return
    if (editingRole) {
      roleForm.setFieldsValue({ code: editingRole.code, name: editingRole.name, description: editingRole.description })
    } else {
      roleForm.resetFields()
    }
  }, [roleFormOpen, editingRole])

  useEffect(() => { void loadSystems() }, [loadSystems])
  useEffect(() => { void loadProjects() }, [loadProjects])

  // S-298：表单操作改在 Modal 的 **afterOpen**（内容挂载后）执行——destroyOnHidden 下
  // 「先 setFieldsValue/resetFields 再 setOpen」打在一只**未连接**的 form 实例上：antd 报警
  // （useForm is not connected to any Form element），值虽不丢但语义不对。
  function closeSystemModal() {
    setSystemOpen(false)
    setEditingSystem(null)
  }

  function closeProjectModal() {
    setProjectOpen(false)
    setEditingProject(null)
  }

  function openEditSystem(system: SutSystem) {
    setEditingSystem(system)
    setSystemOpen(true)
  }

  function openEditProject(project: MyProject) {
    setEditingProject(project)
    setProjectOpen(true)
  }

  /** 打开「对象存储」配置：拉该项目覆盖项 + 生效值（生效值作占位提示，留空即沿用全局）。 */
  async function openStorage(project: MyProject) {
    setStorageProject(project)
    storageForm.resetFields()
    setStorageEffective({})
    setStorageSecretSet(false)
    try {
      const data = await http.get<{
        overrides: Record<string, string>
        secretSet: boolean
        effective: Record<string, string>
      }>(`/api/v1/projects/${project.slug}/storage`)
      setStorageEffective(data.effective ?? {})
      setStorageSecretSet(!!data.secretSet)
      const overrides = data.overrides ?? {}
      storageForm.setFieldsValue({
        enabled: overrides['storage.s3.enabled'],
        endpoint: overrides['storage.s3.endpoint'],
        bucket: overrides['storage.s3.bucket'],
        region: overrides['storage.s3.region'],
        accessKey: overrides['storage.s3.accessKey'],
        secretKey: undefined, // 密钥不回填；留空即不改
      })
    } catch (cause) {
      showError(cause)
      setStorageProject(null)
    }
  }

  function closeStorage() {
    setStorageProject(null)
    storageForm.resetFields()
  }

  async function submitStorage() {
    if (!storageProject) {
      return
    }
    const values = storageForm.getFieldsValue() as Record<string, string | undefined>
    const payload: Record<string, string> = {
      'storage.s3.enabled': values.enabled ?? '',
      'storage.s3.endpoint': values.endpoint ?? '',
      'storage.s3.bucket': values.bucket ?? '',
      'storage.s3.region': values.region ?? '',
      'storage.s3.accessKey': values.accessKey ?? '',
    }
    // 密钥只在填了新值时才提交——留空不动已存密钥
    if (values.secretKey) {
      payload['storage.s3.secretKey'] = values.secretKey
    }
    setStorageSaving(true)
    try {
      await http.put(`/api/v1/projects/${storageProject.slug}/storage`, payload)
      message.success('项目对象存储已保存')
      closeStorage()
    } catch (cause) {
      showError(cause)
    } finally {
      setStorageSaving(false)
    }
  }

  async function submitSystem(values: { name: string; code?: string; description?: string }) {
    setSaving(true)
    try {
      if (editingSystem) {
        await http.put(`/api/v1/systems/${editingSystem.code}`, values)
        message.success('被测系统已更新')
      } else {
        await http.post('/api/v1/systems', values)
        message.success('被测系统已创建')
      }
      closeSystemModal()
      setSystemPage(1)
      await loadSystems()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  async function submitProject(values: { name: string; slug?: string; visibility?: string; systemId?: number }) {
    setSaving(true)
    try {
      if (editingProject) {
        // 标识允许修改
        const updated = await http.put<{ slug: string }>(`/api/v1/projects/${editingProject.slug}`, {
          name: values.name,
          slug: values.slug,
          visibility: values.visibility,
          description: (values as { description?: string }).description,
        })
        // 改的若是当前工作空间的项目，同步工作空间里的标识（否则会带着旧标识 404）
        if (current?.slug === editingProject.slug && updated?.slug) {
          setProject({ ...editingProject, slug: updated.slug, name: values.name })
        }
        message.success('项目已更新')
      } else {
        await http.post('/api/v1/projects', { ...values, systemId: values.systemId ?? systemId })
        message.success('项目已创建')
      }
      closeProjectModal()
      setProjectPage(1)
      await Promise.all([loadProjects(), loadSystems()])
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  async function deleteSystem(system: SutSystem) {
    try {
      await http.del(`/api/v1/systems/${system.code}`)
      message.success('被测系统已删除')
      await Promise.all([loadSystems(), loadProjects()])
    } catch (cause) {
      showError(cause)
    }
  }

  async function deleteProject(project: MyProject) {
    try {
      await http.del(`/api/v1/projects/${project.slug}`)
      message.success('项目已删除')
      await Promise.all([loadProjects(), loadSystems()])
    } catch (cause) {
      showError(cause)
    }
  }

  // ---- 项目成员：分配人员 + 指定其在项目中的角色 ----

  const loadMembers = useCallback(async (project: MyProject) => {
    setMembersLoading(true)
    try {
      setMembers(await http.get<ProjectMember[]>(`/api/v1/projects/${project.slug}/members`))
    } catch (cause) {
      showError(cause)
    } finally {
      setMembersLoading(false)
    }
  }, [])

  function openMembers(project: MyProject) {
    setMembersProject(project)
    setNewMember({ projectRole: 'CONTRIBUTOR' })
    setUserOptions([])
    void loadMembers(project)
  }

  async function searchUsers(keyword: string) {
    try {
      setUserOptions(await http.get<UserOption[]>('/api/v1/users/options', { keyword: keyword || undefined }))
    } catch {
      setUserOptions([])
    }
  }

  async function addMember() {
    if (!membersProject || !newMember.userId) {
      message.warning('请选择用户')
      return
    }
    try {
      await http.post(`/api/v1/projects/${membersProject.slug}/members`, newMember)
      message.success('成员已添加')
      setNewMember({ projectRole: 'CONTRIBUTOR' })
      await loadMembers(membersProject)
    } catch (cause) {
      showError(cause)
    }
  }

  async function removeMember(userId: number) {
    if (!membersProject) {
      return
    }
    try {
      await http.del(`/api/v1/projects/${membersProject.slug}/members/${userId}`)
      message.success('成员已移除')
      await loadMembers(membersProject)
    } catch (cause) {
      showError(cause)
    }
  }

  /** 直接改已有成员的项目角色（不必先移除再加） */
  async function changeMemberRole(userId: number, projectRole: string) {
    if (!membersProject) {
      return
    }
    try {
      await http.put(`/api/v1/projects/${membersProject.slug}/members/${userId}`, { projectRole })
      message.success('项目角色已更新')
      await loadMembers(membersProject)
    } catch (cause) {
      showError(cause)
    }
  }

  // ---- 项目角色（仅平台管理员维护；成员分配也用它）----

  const loadProjectRoles = useCallback(async () => {
    setRolesLoading(true)
    try {
      setProjectRoles(await http.get<ProjectRole[]>('/api/v1/project-roles'))
    } catch {
      setProjectRoles([])
    } finally {
      setRolesLoading(false)
    }
  }, [])

  useEffect(() => { void loadProjectRoles() }, [loadProjectRoles])
  useEffect(() => {
    http.get<PermissionNode[]>('/api/v1/permissions').then((data) => setPermissions(data ?? [])).catch(() => setPermissions([]))
  }, [])

  /** 项目角色下拉（成员分配用）：编码 → 名称 */
  const roleOptions = useMemo(
    () => projectRoles.map((role) => ({ value: role.code, label: role.name })),
    [projectRoles],
  )
  /** 项目级权限点树（授权弹窗用） */
  const permissionTree = useMemo(() => projectTreeData(permissions), [permissions])

  function openRoleForm(role?: ProjectRole) {
    setEditingRole(role ?? null)
    setRoleFormOpen(true)
  }

  async function submitRole(values: { code?: string; name: string; description?: string }) {
    try {
      if (editingRole) {
        await http.put(`/api/v1/project-roles/${editingRole.id}`, { name: values.name, description: values.description })
        message.success('项目角色已更新')
      } else {
        await http.post('/api/v1/project-roles', values)
        message.success('项目角色已创建')
      }
      setRoleFormOpen(false)
      setEditingRole(null)
      await loadProjectRoles()
    } catch (cause) {
      showError(cause)
    }
  }

  async function removeRole(role: ProjectRole) {
    try {
      await http.del(`/api/v1/project-roles/${role.id}`)
      message.success('项目角色已删除')
      await loadProjectRoles()
    } catch (cause) {
      showError(cause)
    }
  }

  function openAssign(role: ProjectRole) {
    setAssignChecked(role.permissionCodes ?? [])
    setAssigningRole(role)
  }

  async function saveAssign() {
    if (!assigningRole) {
      return
    }
    setAssignSaving(true)
    try {
      // 权限树三级（模块→资源→操作）；分组节点是合成键（module:/res:），只保存真实权限码
      const permissionCodes = assignChecked.filter((code) => !code.startsWith('module:') && !code.startsWith('res:'))
      await http.post(`/api/v1/project-roles/${assigningRole.id}/permissions`, { permissionCodes })
      message.success('权限已保存')
      setAssigningRole(null)
      await loadProjectRoles()
    } catch (cause) {
      showError(cause)
    } finally {
      setAssignSaving(false)
    }
  }

  function enter(project: MyProject) {
    setProject(project)
    message.success(`已切换到项目「${project.name}」`)
  }

  const columns: DataTableColumn<MyProject>[] = [
    {
      title: '项目',
      key: 'name',
      // 两行文字（项目名 + slug）；不给 minWidth 会按兜底 120 算，长名仍显挤
      minWidth: 260,
      render: (_, project) => (
        <Space orientation="vertical" size={0}>
          <Typography.Text strong>{project.name}</Typography.Text>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>{project.slug}</Typography.Text>
        </Space>
      ),
    },
    { title: '所属系统', dataIndex: 'systemName', sortable: true, width: 160, render: (value?: string) => value || '—' },
    {
      title: '可见性',
      dataIndex: 'visibility', sortable: true,
      width: 90,
      render: (value: string) => (
        <Tag color={value === 'PRIVATE' ? 'orange' : 'blue'}>{value === 'PRIVATE' ? '成员可见' : '公开'}</Tag>
      ),
    },
    { title: '我的角色', dataIndex: 'role', sortable: true, width: 120, render: (value?: string) => value || <Typography.Text type="secondary">—</Typography.Text> },
    { title: '成员', dataIndex: 'memberCount', sortable: true, width: 70, render: (value?: number) => value ?? 0 },
    {
      title: '操作',
      key: 'actions',
      width: 330,
      fixed: 'right',
      render: (_, project) => (
        <Space size={4}>
          <Button type="link" onClick={() => enter(project)}>进入</Button>
          <Button type="link" onClick={() => { setProject(project); navigate('/board') }}>看板</Button>
          <Button type="link" onClick={() => openMembers(project)}>成员</Button>
          {(isAdmin || project.role === 'MAINTAINER') && (
            <Button type="link" onClick={() => void openStorage(project)}>存储</Button>
          )}
          <Button type="link" onClick={() => openEditProject(project)}>编辑</Button>
          <Popconfirm title="删除该项目？" description="项目下的业务数据将不可达。" onConfirm={() => void deleteProject(project)}>
            <Button type="link" danger>删除</Button>
          </Popconfirm>
        </Space>
      ),
    },
  ]

  return (
    <Row gutter={16}>
      <Col xs={24} lg={8} xl={7}>
        <Card
          title="被测系统"
          styles={{ body: { paddingTop: 8 } }}
          extra={
            <Button
              type="primary"
              size="small"
              icon={<PlusOutlined />}
              onClick={() => { setEditingSystem(null); setSystemOpen(true) }}
            >
              新建
            </Button>
          }
        >
          <Input.Search
            allowClear
            placeholder="搜索系统名称 / 标识"
            style={{ marginBottom: 8 }}
            onSearch={(value) => { setSystemPage(1); setSystemKeyword(value.trim()) }}
          />
          <List
            size="small"
            loading={systemsLoading}
            dataSource={systems}
            locale={{ emptyText: <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="没有系统" /> }}
            renderItem={(system) => (
              <List.Item
                style={{
                  cursor: 'pointer',
                  background: systemId === system.id ? '#e6f4ff' : undefined,
                  paddingInline: 8,
                }}
                onClick={() => { setSystemId(system.id); setProjectPage(1) }}
                actions={[
                  <EditOutlined
                    key="edit"
                    title="编辑"
                    onClick={(event) => { event.stopPropagation(); openEditSystem(system) }}
                  />,
                  <Popconfirm
                    key="delete"
                    title="删除该被测系统？"
                    description="仅当系统下没有项目时可删。"
                    onConfirm={() => void deleteSystem(system)}
                    onCancel={(event) => event?.stopPropagation()}
                  >
                    <DeleteOutlined title="删除" onClick={(event) => event.stopPropagation()} />
                  </Popconfirm>,
                ]}
              >
                <List.Item.Meta
                  title={<Typography.Text strong>{system.name}</Typography.Text>}
                  description={
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      {system.code} · 项目 {system.projectCount ?? 0}
                    </Typography.Text>
                  }
                />
              </List.Item>
            )}
          />
          <div style={{ textAlign: 'center', marginTop: 8 }}>
            <Space size={4}>
              <Button size="small" type={systemId === null ? 'primary' : 'default'} onClick={() => { setSystemId(null); setProjectPage(1) }}>
                全部项目
              </Button>
            </Space>
          </div>
          {systemTotal > PAGE_SIZE && (
            <Pagination
              size="small"
              style={{ marginTop: 8, textAlign: 'center' }}
              current={systemPage}
              pageSize={PAGE_SIZE}
              total={systemTotal}
              showSizeChanger={false}
              onChange={setSystemPage}
            />
          )}
        </Card>
      </Col>

      <Col xs={24} lg={16} xl={17}>
        <Card
          title="项目"
          extra={
            <Space>
              <Input.Search
                allowClear
                placeholder="搜索项目名称 / 标识"
                style={{ width: 240 }}
                onSearch={(value) => { setProjectPage(1); setProjectKeyword(value.trim()) }}
              />
              {isAdmin && (
                <Button icon={<TeamOutlined />} onClick={() => setRolesOpen(true)}>
                  项目角色
                </Button>
              )}
              <Button
                type="primary"
                icon={<PlusOutlined />}
                onClick={() => { setEditingProject(null); setProjectOpen(true) }}
              >
                新建项目
              </Button>
            </Space>
          }
        >
          <DataTable tableKey="host.projects.list"
            rowKey="id"
            size="small"
            columns={columns}
            dataSource={projects}
            loading={projectsLoading}
            pagination={{
              current: projectPage,
              pageSize: PAGE_SIZE,
              total: projectTotal,
              showSizeChanger: false,
              showTotal: (count) => `共 ${count} 个项目`,
              onChange: setProjectPage,
            }}
          />
        </Card>
      </Col>

      <Modal
        title={editingSystem ? '编辑被测系统' : '新建被测系统'}
        open={systemOpen}
        onCancel={closeSystemModal}
        confirmLoading={saving}
        onOk={() => systemForm.submit()}
        destroyOnHidden
      >
        <Form form={systemForm} layout="vertical" onFinish={submitSystem}>
          <Form.Item name="name" label="名称" rules={[{ required: true, message: '请输入系统名称' }]}>
            <Input autoFocus />
          </Form.Item>
          <Form.Item name="code" label="标识" extra="URL 用；需唯一（小写字母、数字与连字符）">
            <Input placeholder="如 pay-platform" />
          </Form.Item>
          <Form.Item name="description" label="描述" getValueFromEvent={(value: string) => value}>
            <MarkdownEditor />
          </Form.Item>
        </Form>
      </Modal>

      <Modal
        title={editingProject ? '编辑项目' : '新建项目'}
        open={projectOpen}
        onCancel={closeProjectModal}
        confirmLoading={saving}
        onOk={() => projectForm.submit()}
        destroyOnHidden
      >
        <Form form={projectForm} layout="vertical" onFinish={submitProject} initialValues={{ visibility: 'PRIVATE' }}>
          {!editingProject && (
            <Form.Item
              name="systemId"
              label="所属被测系统"
              initialValue={systemId ?? undefined}
              rules={[{ required: true, message: '请选择所属系统' }]}
            >
              <Select
                showSearch
                filterOption={false}
                placeholder="选择系统"
                options={systems.map((system) => ({ value: system.id, label: system.name }))}
              />
            </Form.Item>
          )}
          <Form.Item name="name" label="名称" rules={[{ required: true, message: '请输入项目名称' }]}>
            <Input autoFocus={!!editingProject} />
          </Form.Item>
          <Form.Item name="slug" label="标识" extra="URL 用；需唯一（小写字母、数字与连字符）">
            <Input placeholder="如 pay-center" />
          </Form.Item>
          <Form.Item name="visibility" label="可见性">
            <Select
              options={[
                { value: 'PRIVATE', label: '成员可见（仅项目成员）' },
                { value: 'PUBLIC', label: '公开（所有登录用户可见）' },
              ]}
            />
          </Form.Item>
          <Form.Item name="description" label="描述" getValueFromEvent={(value: string) => value}>
            <MarkdownEditor />
          </Form.Item>
        </Form>
      </Modal>
      <Modal
        title={`对象存储 · ${storageProject?.name ?? ''}`}
        open={storageProject !== null}
        onCancel={closeStorage}
        confirmLoading={storageSaving}
        onOk={() => void submitStorage()}
        okText="保存"
        destroyOnHidden
        width={560}
      >
        <Alert
          type="info"
          showIcon
          style={{ marginBottom: 12 }}
          message="留空 = 沿用全局存储"
          description={storageSecretSet
            ? '已配置密钥；密钥框留空表示不修改，填了新的才会覆盖。'
            : '未配置密钥；确需本项目走对象存储时再填。'}
        />
        <Form form={storageForm} layout="vertical">
          <Form.Item name="enabled" label="对象存储（S3）">
            <Select
              allowClear
              placeholder="沿用全局"
              options={[
                { value: 'true', label: '开启（本项目用对象存储）' },
                { value: 'false', label: '关闭（本项目落本机磁盘）' },
              ]}
            />
          </Form.Item>
          <Form.Item name="endpoint" label="对象存储地址">
            <Input placeholder={storageEffective['storage.s3.endpoint'] || '沿用全局'} />
          </Form.Item>
          <Form.Item name="bucket" label="对象存储桶">
            <Input placeholder={storageEffective['storage.s3.bucket'] || '沿用全局'} />
          </Form.Item>
          <Form.Item name="region" label="区域">
            <Input placeholder={storageEffective['storage.s3.region'] || '沿用全局'} />
          </Form.Item>
          <Form.Item name="accessKey" label="Access Key">
            <Input placeholder={storageEffective['storage.s3.accessKey'] || '沿用全局'} />
          </Form.Item>
          <Form.Item name="secretKey" label="Secret Key">
            <Input.Password
              placeholder={storageSecretSet ? '已设置，留空不改' : '未设置（沿用全局）'}
              autoComplete="new-password"
            />
          </Form.Item>
        </Form>
      </Modal>
      <Modal
        title={`成员 · ${membersProject?.name ?? ''}`}
        open={membersProject !== null}
        onCancel={() => setMembersProject(null)}
        footer={null}
        width={820}
        destroyOnHidden
      >
        <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
          <Space.Compact style={{ width: '100%' }}>
            <Select
              showSearch
              filterOption={false}
              style={{ flex: 1 }}
              placeholder="搜索用户名 / 昵称"
              value={newMember.userId}
              onSearch={searchUsers}
              onOpenChange={(open) => {
                if (open) {
                  void searchUsers('')
                }
              }}
              onChange={(value: number) => setNewMember((prev) => ({ ...prev, userId: value }))}
              options={userOptions.map((user) => ({
                value: user.id,
                label: user.nickname ? `${user.nickname}（${user.username}）` : user.username,
              }))}
            />
            <Select
              style={{ width: 210 }}
              value={newMember.projectRole}
              onChange={(value: string) => setNewMember((prev) => ({ ...prev, projectRole: value }))}
              options={roleOptions}
            />
            <Button type="primary" onClick={() => void addMember()}>
              添加
            </Button>
          </Space.Compact>

          <DataTable tableKey="host.projects.members"
            rowKey="userId"
            size="small"
            loading={membersLoading}
            dataSource={members}
            pagination={false}
            columns={[
              {
                title: '用户',
                key: 'user',
                render: (_, member: ProjectMember) =>
                  member.nickname ? `${member.nickname}（${member.username}）` : member.username,
              },
              {
                title: '项目角色',
                dataIndex: 'projectRole', sortable: true,
                width: 180,
                // 直接在下拉里改角色（不必先移除再加）
                render: (value: string, member: ProjectMember) => (
                  <Select
                    size="small"
                    style={{ width: 150 }}
                    value={value}
                    options={roleOptions}
                    onChange={(next: string) => void changeMemberRole(member.userId, next)}
                  />
                ),
              },
              {
                title: '操作',
                key: 'action',
                width: 90,
                render: (_, member: ProjectMember) => (
                  <Popconfirm title="移除该成员？" onConfirm={() => void removeMember(member.userId)}>
                    <Button type="link" danger>
                      移除
                    </Button>
                  </Popconfirm>
                ),
              },
            ]}
          />
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            成员才能看到「成员可见」的项目；公开项目对所有登录用户可见，但仍按角色控制改写权限。
          </Typography.Text>
        </Space>
      </Modal>

      {/* 项目角色：真角色 + 项目级权限点（替代早先的字符串配置） */}
      <Modal
        title="项目角色"
        open={rolesOpen}
        onCancel={() => setRolesOpen(false)}
        footer={null}
        width={820}
        destroyOnHidden
      >
        <Alert
          type="info"
          showIcon
          style={{ marginBottom: 12 }}
          message="项目角色只在本项目内生效"
          description="在「项目 → 成员」里给成员指派项目角色。用户在某项目的有效权限 = 系统角色权限点 ∪ 该项目角色权限点；平台级权限点不会出现在这里。"
        />
        <Space style={{ marginBottom: 8 }}>
          <Button type="primary" icon={<PlusOutlined />} onClick={() => openRoleForm()}>新建角色</Button>
        </Space>
        <DataTable tableKey="host.projects.roles"
          rowKey="id"
          size="small"
          loading={rolesLoading}
          dataSource={projectRoles}
          pagination={false}
          columns={[
            {
              title: '角色', key: 'role',
              render: (_, role: ProjectRole) => (
                <Space orientation="vertical" size={0}>
                  <Space size={4}>
                    <Typography.Text strong>{role.name}</Typography.Text>
                    {role.builtin && <Tag>内置</Tag>}
                  </Space>
                  <Typography.Text type="secondary" style={{ fontSize: 12 }} code>{role.code}</Typography.Text>
                </Space>
              ),
            },
            { title: '说明', dataIndex: 'description', sortable: true, render: (value?: string) => value || '—' },
            {
              title: '权限点', key: 'permissions', width: 90,
              render: (_, role: ProjectRole) => role.permissionCodes?.length ?? 0,
            },
            { title: '成员数', dataIndex: 'memberCount', sortable: true, width: 90, render: (count?: number) => count ?? 0 },
            {
              title: '操作', key: 'actions', width: 220,
              render: (_, role: ProjectRole) => (
                <Space size={4}>
                  <Button type="link" onClick={() => openAssign(role)}>分配权限</Button>
                  <Button type="link" onClick={() => openRoleForm(role)}>编辑</Button>
                  <Popconfirm title="删除该角色？" disabled={role.builtin} onConfirm={() => void removeRole(role)}>
                    <Button type="link" danger disabled={role.builtin}>删除</Button>
                  </Popconfirm>
                </Space>
              ),
            },
          ]}
        />
      </Modal>

      {/* 新建 / 编辑项目角色 */}
      <Modal
        title={editingRole ? '编辑项目角色' : '新建项目角色'}
        open={roleFormOpen}
        onCancel={() => { setRoleFormOpen(false); setEditingRole(null) }}
        onOk={() => roleForm.submit()}
        destroyOnHidden
      >
        <Form form={roleForm} layout="vertical" onFinish={submitRole}>
          <Form.Item
            name="code"
            label="角色编码"
            rules={[
              { required: true, message: '请输入角色编码' },
              { pattern: /^[A-Z][A-Z0-9_]*$/, message: '大写字母开头，可含数字与下划线' },
            ]}
          >
            <Input disabled={!!editingRole} placeholder="如 QA_LEAD" />
          </Form.Item>
          <Form.Item name="name" label="角色名称" rules={[{ required: true, message: '请输入角色名称' }]}>
            <Input />
          </Form.Item>
          <Form.Item name="description" label="说明" getValueFromEvent={(value: string) => value}>
            <MarkdownEditor />
          </Form.Item>
        </Form>
      </Modal>

      {/* 分配项目级权限点 */}
      <Modal
        title={assigningRole ? `分配权限：${assigningRole.name}` : '分配权限'}
        open={assigningRole !== null}
        onCancel={() => setAssigningRole(null)}
        confirmLoading={assignSaving}
        onOk={() => void saveAssign()}
        width={560}
        destroyOnHidden
      >
        {permissionTree.length === 0 ? (
          <Typography.Text type="secondary">没有可分配的项目级权限点（插件未启用或权限点都属平台级）</Typography.Text>
        ) : (
          <Tree
            checkable
            selectable={false}
            defaultExpandAll
            treeData={permissionTree}
            checkedKeys={assignChecked}
            onCheck={(keys) => setAssignChecked((Array.isArray(keys) ? keys : keys.checked).map(String))}
          />
        )}
      </Modal>
    </Row>
  )
}
