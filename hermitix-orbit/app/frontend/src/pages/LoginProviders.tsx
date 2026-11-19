import { useCallback, useEffect, useState } from 'react'
import { Button, Card, Form, Input, Modal, Popconfirm, Select, Space, Switch, Table, Tag, Typography, message } from 'antd'
import type { ColumnsType } from 'antd/es/table'
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons'
import { http } from '../api/http'
import { showError } from '@hermitix-orbit/plugin-ui'

/**
 * 系统设置 → **登录方式**（平台管理员）：配置 SSO——**通用协议** OAuth2 / OIDC / LDAP·AD / SAML 2.0。
 *
 * <p><b>配置从简</b>：选类型即可，预设会自动带出地址 / scope；只填必要的 clientId / secret 就行。
 * 密钥读取时掩码，保存时「留空 / 显示 ****** = 不修改」。真实验证去登录页点该登录方式按钮走一遍。</p>
 */
interface Provider {
  id: number
  type: string
  name: string
  enabled: number
  clientId?: string | null
  clientSecret?: string | null
  authorizeUrl?: string | null
  tokenUrl?: string | null
  userinfoUrl?: string | null
  scopes?: string | null
  ldapUrl?: string | null
  ldapBaseDn?: string | null
  ldapUserDnPattern?: string | null
  ldapAttrUsername?: string | null
  ldapAttrEmail?: string | null
  samlIdpSsoUrl?: string | null
  samlIdpCert?: string | null
  samlSpEntityId?: string | null
  autoCreate?: number
}

// S-130：登录方式类型**只保留通用协议**——厂商专属（GitHub / 企微 / 钉钉 / 飞书 …）已移除，
// 接这些 IdP 时选「通用 OAuth2 / OIDC」自行填端点。
const TYPES = [
  { value: 'OIDC', label: '通用 OIDC' },
  { value: 'OAUTH2', label: '通用 OAuth2' },
  { value: 'LDAP', label: 'LDAP / AD' },
  { value: 'SAML', label: 'SAML 2.0' },
]
const TYPE_LABEL: Record<string, string> = Object.fromEntries(TYPES.map((t) => [t.value, t.label]))
const catOf = (type: string) => (type === 'LDAP' ? 'ldap' : type === 'SAML' ? 'saml' : 'oauth')

interface Draft { type: string; name: string; enabled: boolean }
const EMPTY: Draft = { type: 'OIDC', name: '', enabled: true }

export default function LoginProviders() {
  const [rows, setRows] = useState<Provider[]>([])
  const [loading, setLoading] = useState(false)
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<Provider | null>(null)
  const [saving, setSaving] = useState(false)
  const [form] = Form.useForm()

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<Provider[]>('/api/v1/login-providers')) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [])
  useEffect(() => { void load() }, [load])

  function openEditor(row?: Provider) {
    setEditing(row ?? null)
    form.setFieldsValue(row ?? EMPTY)
    setOpen(true)
  }

  async function submit() {
    const values = await form.validateFields()
    setSaving(true)
    try {
      if (editing) {
        await http.put(`/api/v1/login-providers/${editing.id}`, values)
      } else {
        await http.post('/api/v1/login-providers', values)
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

  async function toggle(row: Provider, enabled: boolean) {
    try {
      await http.put(`/api/v1/login-providers/${row.id}`, { ...row, enabled })
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function remove(row: Provider) {
    try {
      await http.del(`/api/v1/login-providers/${row.id}`)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function test(row: Provider) {
    try {
      const result = await http.post<{ ok: boolean; message: string }>(`/api/v1/login-providers/${row.id}/test`, {})
      result?.ok ? message.success(result.message) : message.warning(result.message)
    } catch (cause) {
      showError(cause)
    }
  }

  const type = Form.useWatch('type', form) as string | undefined
  const category = catOf(type ?? 'OIDC')

  const columns: ColumnsType<Provider> = [
    { title: '类型', dataIndex: 'type', width: 130, render: (value: string) => <Tag color="blue">{TYPE_LABEL[value] ?? value}</Tag> },
    { title: '名称', dataIndex: 'name', ellipsis: true },
    { title: '启用', dataIndex: 'enabled', width: 80, render: (value: number, row) => <Switch size="small" checked={value !== 0} onChange={(next) => void toggle(row, next)} /> },
    {
      title: '操作', key: 'actions', width: 200,
      render: (_, row) => (
        <Space size={2}>
          <Button type="link" size="small" onClick={() => void test(row)}>测试</Button>
          <Button type="link" size="small" onClick={() => openEditor(row)}>编辑</Button>
          <Popconfirm title={`删除「${row.name}」？`} onConfirm={() => void remove(row)}>
            <Button type="link" size="small" danger>删除</Button>
          </Popconfirm>
        </Space>
      ),
    },
  ]

  return (
    <Card
      title="登录方式"
      extra={(
        <Space>
          <Button type="primary" icon={<PlusOutlined />} onClick={() => openEditor()}>新建登录方式</Button>
          <Button icon={<ReloadOutlined />} onClick={() => void load()} loading={loading}>刷新</Button>
        </Space>
      )}
    >
      <Typography.Paragraph type="secondary">
        配好的登录方式会出现在**登录页**上（按钮或账号密码弹窗）。客户端密钥等敏感信息在列表里**掩码**显示；
        编辑时留空表示不修改。完整生效请到登录页点一下对应按钮走一遍。
      </Typography.Paragraph>
      <Table<Provider> rowKey="id" size="small" columns={columns} dataSource={rows} loading={loading} pagination={false} />

      <Modal
        title={editing ? `编辑登录方式：${editing.name}` : '新建登录方式'}
        open={open} onCancel={() => setOpen(false)} onOk={() => void submit()}
        confirmLoading={saving} width={720} destroyOnHidden
      >
        <Form form={form} layout="vertical">
          <Space size={12} style={{ display: 'flex' }}>
            <Form.Item name="type" label="类型" style={{ width: 180 }} rules={[{ required: true }]}>
              <Select options={TYPES} />
            </Form.Item>
            <Form.Item name="name" label="名称（登录页按钮上显示）" style={{ flex: 1 }} rules={[{ required: true, message: '请输入名称' }]}>
              <Input placeholder="如：公司 LDAP / 内部 OIDC" />
            </Form.Item>
            <Form.Item name="enabled" label="启用" valuePropName="checked" style={{ width: 80 }}>
              <Switch />
            </Form.Item>
          </Space>

          {category === 'oauth' && (
            <>
              <Space size={12} style={{ display: 'flex' }}>
                <Form.Item name="clientId" label="Client ID / 应用 ID" style={{ flex: 1 }}><Input /></Form.Item>
                <Form.Item name="clientSecret" label="Client Secret" style={{ flex: 1 }} tooltip="编辑时留空 = 不修改">
                  <Input.Password placeholder="编辑时留空表示不修改" />
                </Form.Item>
              </Space>
              <Form.Item name="authorizeUrl" label="授权地址（authorize）" rules={[{ required: true, message: '请填写授权地址' }]}><Input /></Form.Item>
              <Form.Item name="tokenUrl" label="令牌地址（token）" rules={[{ required: true, message: '请填写令牌地址' }]}><Input /></Form.Item>
              <Form.Item name="userinfoUrl" label="用户信息地址（userinfo）" rules={[{ required: true, message: '请填写用户信息地址' }]}><Input /></Form.Item>
              <Form.Item name="scopes" label="Scope"><Input placeholder="空格分隔，如 openid profile email" /></Form.Item>
            </>
          )}

          {category === 'ldap' && (
            <>
              <Form.Item name="ldapUrl" label="LDAP 地址" rules={[{ required: true, message: '请填写 LDAP 地址' }]}>
                <Input placeholder="ldap://host:389" />
              </Form.Item>
              <Form.Item name="ldapUserDnPattern" label="用户 DN 模板" tooltip="用 {0} 代表用户名；留空则按「用户名属性=用户名,BaseDN」拼">
                <Input placeholder="uid={0},ou=users,dc=example,dc=com" />
              </Form.Item>
              <Space size={12} style={{ display: 'flex' }}>
                <Form.Item name="ldapBaseDn" label="Base DN" style={{ flex: 1 }}><Input placeholder="dc=example,dc=com" /></Form.Item>
                <Form.Item name="ldapAttrUsername" label="用户名属性" style={{ width: 140 }}><Input placeholder="uid" /></Form.Item>
                <Form.Item name="ldapAttrEmail" label="邮箱属性" style={{ width: 140 }}><Input placeholder="mail" /></Form.Item>
              </Space>
            </>
          )}

          {category === 'saml' && (
            <>
              <Form.Item name="samlIdpSsoUrl" label="IdP SSO 地址" rules={[{ required: true, message: '请填写 IdP SSO 地址' }]}><Input /></Form.Item>
              <Form.Item name="samlSpEntityId" label="SP EntityId" rules={[{ required: true, message: '请填写 SP EntityId' }]}><Input /></Form.Item>
              <Form.Item name="samlIdpCert" label="IdP 签名证书（PEM）" tooltip="编辑时留空 = 不修改" rules={[{ required: true, message: '请粘贴 IdP 证书' }]}>
                <Input.TextArea autoSize={{ minRows: 4, maxRows: 10 }} placeholder="-----BEGIN CERTIFICATE----- … -----END CERTIFICATE-----" />
              </Form.Item>
            </>
          )}

          <Form.Item name="autoCreate" label="自动建号" valuePropName="checked" getValueFromEvent={(checked: boolean) => (checked ? 1 : 0)}
            getValueProps={(value: number) => ({ checked: value !== 0 })} tooltip="开启后：目录里存在、平台还没有的账号，首次 SSO 登录自动建号（不给角色，需管理员授权）">
            <Switch />
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  )
}
