import { useCallback, useEffect, useState } from 'react'
import {
  Button, Card, Form, Input, InputNumber, Modal, Popconfirm, Radio, Space, Switch, Tag,
  Tabs, Typography, message,
} from 'antd'
import { PlusOutlined } from '@ant-design/icons'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import PolicyRules from './PolicyRules'
import PolicyViolations from './PolicyViolations'

/** 规范档（后端 `kernel.policyProfile.list` 原样返回，snake_case）。 */
interface Profile {
  id: number; scope: string; project_id?: number | null; work_type?: string | null
  name: string; enabled: number; create_time?: string | null
}

const SCOPE_LABEL: Record<string, string> = { GLOBAL: '平台级', PROJECT: '项目级' }

/**
 * 测试规范配置页：三个页签——规范档 / 规则 / 违规记录。
 *
 * <p>S-196 补的缺口：规则与违规的接口此前**有接口无页面**，规范档的 PUT 又不写规则，
 * 于是规则根本建不出来（策略功能实际是死的）。规则编辑语义见 {@link PolicyRules}。</p>
 */
export default function PolicyList({ http, hasPermission, user }: PluginPageProps) {
  const canManage = hasPermission('policy:manage')
  // T-3 第九批：批量删除选中集（同前八批模式；GLOBAL 档仅平台管理员可删）
  const [selectedIds, setSelectedIds] = useState<number[]>([])

  /** T-3 批量删除：逐条删（无批量端点），allSettled 兜底——部分失败也如实报数 */
  async function batchRemove() {
    const results = await Promise.allSettled(selectedIds.map((id) => http.del(`/api/v1/policies/${id}`)))
    const ok = results.filter((r) => r.status === 'fulfilled').length
    const fail = results.length - ok
    message.success(`已删除 ${ok} 个规范档${fail > 0 ? `，失败 ${fail} 个（GLOBAL 档需平台管理员）` : ''}`)
    setSelectedIds([])
    await load()
  }
  const canManagePlatform = hasPermission('policy:manage:platform')
  const [tab, setTab] = useState('profiles')
  const [profiles, setProfiles] = useState<Profile[]>([])
  const [total, setTotal] = useState(0)
  const [pageNum, setPageNum] = useState(1)
  const [pageSize, setPageSize] = useState(20)
  const [loading, setLoading] = useState(false)
  const [formOpen, setFormOpen] = useState(false)
  const [editing, setEditing] = useState<Profile | null>(null)
  const [ruleProfileId, setRuleProfileId] = useState<number | undefined>(undefined)
  const [form] = Form.useForm()

  const load = useCallback(async () => {
    setLoading(true)
    try {
      // 服务端分页：页码 / 每页条数交给后端（曾只取第 1 页 100 条再本地分页——超 100 就静默丢、页码也是假的）
      const page = await http.get<{ list: Profile[]; total: number }>('/api/v1/policies', { pageNum, pageSize })
      setProfiles(page.list ?? [])
      setTotal(page.total ?? 0)
      // 规则页签需要先选中一个规范档：默认选第一个（保留用户已选的）
      setRuleProfileId((prev) => prev ?? page.list?.[0]?.id)
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http, pageNum, pageSize])

  useEffect(() => { void load() }, [load])

  useEffect(() => {
    if (!formOpen) return
    if (editing) {
      form.setFieldsValue({
        scope: editing.scope, name: editing.name, project_id: editing.project_id,
        work_type: editing.work_type, enabled: editing.enabled === 1,
      })
    } else {
      form.resetFields()
      form.setFieldsValue({ scope: 'GLOBAL', enabled: true })
    }
  }, [formOpen, editing])

  // S-298：表单填充改在**弹窗打开后**执行（useEffect 时序）——destroyOnHidden 下
  // 「先 setFieldsValue 再 setFormOpen」打的是未连接的 form 实例（antd 报警）。
  const openProfileForm = (record: Profile | null) => {
    setEditing(record)
    setFormOpen(true)
  }

  const submitProfile = async () => {
    try {
      const values = await form.validateFields()
      // enabled 只认数字（后端 intOf 非 Number 一律当 1）——Switch 给的是布尔，必须转 1/0
      const payload = { ...values, enabled: values.enabled ? 1 : 0 }
      if (editing) {
        await http.put(`/api/v1/policies/${editing.id}`, payload)
      } else {
        await http.post('/api/v1/policies', payload)
      }
      message.success(editing ? '已更新' : '已新建')
      setFormOpen(false)
      void load()
    } catch (cause) {
      showError(cause)
    }
  }

  const profileColumns = [
    { title: '规范档', dataIndex: 'name', key: 'name', width: 220 },
    { title: '作用域', dataIndex: 'scope', key: 'scope', width: 110,
      render: (scope: string) => <Tag color={scope === 'GLOBAL' ? 'purple' : 'blue'}>{SCOPE_LABEL[scope]}</Tag> },
    { title: '项目', dataIndex: 'project_id', key: 'project_id', width: 100,
      render: (pid: number | null, record: Profile) => record.scope === 'PROJECT' ? String(pid ?? '-') : '-' },
    { title: '工作类型', dataIndex: 'work_type', key: 'work_type', width: 120,
      render: (t: string | null) => t ?? '-' },
    { title: '状态', dataIndex: 'enabled', key: 'enabled', width: 100,
      render: (enabled: number) => <Tag color={enabled === 1 ? 'green' : 'default'}>
        {enabled === 1 ? '启用' : '停用'}
      </Tag> },
    {
      title: '操作', dataIndex: 'id', key: 'actions', width: 210, resizable: false,
      render: (_: unknown, record: Profile) => (
        <Space size={4}>
          <Button type="link" size="small"
            onClick={() => { setRuleProfileId(record.id); setTab('rules') }}>规则</Button>
          {canManage && (
            <>
              <Button type="link" size="small" onClick={() => openProfileForm(record)}
                disabled={record.scope === 'GLOBAL' && !canManagePlatform}>编辑</Button>
              <Popconfirm title={`确定删除「${record.name}」？`} onConfirm={() => {
                void http.del(`/api/v1/policies/${record.id}`).then(() => { message.success('已删除'); void load() })
              }}>
                <Button type="link" danger size="small">删除</Button>
              </Popconfirm>
            </>
          )}
        </Space>
      ),
    },
  ]

  const scopeDisabled = editing ? (editing.scope === 'GLOBAL' && !canManagePlatform) : false

  const profilesTab = (
    <>
      {canManage && (
        <Space style={{ marginBottom: 12 }}>
          {selectedIds.length > 0 && (
            <Popconfirm title={`确认删除选中的 ${selectedIds.length} 个规范档？`} onConfirm={() => void batchRemove()}>
              <Button danger>批量删除（{selectedIds.length}）</Button>
            </Popconfirm>
          )}
          <Button type="primary" icon={<PlusOutlined />} onClick={() => openProfileForm(null)}
            disabled={!canManagePlatform}>新建规范档</Button>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            新建后到「规则」页签给它配规则——规则不配，规范不生效。
          </Typography.Text>
        </Space>
      )}
      <DataTable tableKey="policy.profiles" dataSource={profiles} loading={loading}
        user={user} rowKey="id" columns={profileColumns}
        rowSelection={canManage ? { selectedRowKeys: selectedIds, onChange: (keys) => setSelectedIds(keys as number[]) } : undefined}
        pagination={{
          current: pageNum, pageSize, total, showSizeChanger: true,
          showTotal: (count) => `共 ${count} 条`,
          onChange: (page, size) => { setPageNum(page); setPageSize(size) },
        }} />
    </>
  )

  return (
    <Card title={<PageTitle text="测试规范" topic="policy.list" />}>
      <Tabs activeKey={tab} onChange={setTab} items={[
        { key: 'profiles', label: '规范档', children: profilesTab },
        { key: 'rules', label: '规则', children: (
          <PolicyRules http={http} hasPermission={hasPermission} profiles={profiles}
            profileId={ruleProfileId} onProfileIdChange={setRuleProfileId} />
        ) },
        { key: 'violations', label: '违规记录', children: <PolicyViolations http={http} /> },
      ]} />

      <Modal title={editing ? '编辑规范档' : '新建规范档'} open={formOpen}
        onCancel={() => setFormOpen(false)} onOk={submitProfile} destroyOnHidden width={520}>
        <Form form={form} layout="vertical" onFinish={submitProfile}>
          <Form.Item label="作用域" name="scope" rules={[{ required: true, message: '请选择作用域' }]}>
            <Radio.Group>
              <Radio value="GLOBAL">平台级（所有项目）</Radio>
              <Radio value="PROJECT">项目级（指定项目）</Radio>
            </Radio.Group>
          </Form.Item>
          <Form.Item label="名称" name="name" rules={[{ required: true, message: '请输入名称' }]}>
            <Input />
          </Form.Item>
          <Form.Item label="项目 ID" name="project_id">
            <InputNumber disabled={scopeDisabled} />
          </Form.Item>
          <Form.Item label="工作类型" name="work_type">
            <Input placeholder="如 functional、performance；为空表示该项目全部类型" />
          </Form.Item>
          <Form.Item label="启用" name="enabled" valuePropName="checked">
            <Switch />
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  )
}
