import { useEffect, useState } from 'react'
import { Button, Card, Divider, Form, Input, Modal, Space, Typography, message } from 'antd'
import { http, ApiError } from '../api/http'
import { showError } from '@hermitix-orbit/plugin-ui'
import { useAuth } from '../auth/AuthContext'
import type { Branding } from '../api/types'

/** `/api/v1/auth/setup` 的形状：库中是否还没有任何用户，以及自助注册是否开放。 */
interface SetupStatus {
  needsSetup: boolean
  registrationEnabled: boolean
}

/** 已启用的登录方式（`GET /api/v1/auth/providers`，匿名）：REDIRECT=跳 IdP，CREDENTIAL=就地填账号密码（LDAP）。 */
interface LoginProvider {
  id: number
  type: string
  name: string
  mode: 'REDIRECT' | 'CREDENTIAL'
}

/**
 * 登录 / 注册页。
 *
 * <p>平台**没有内置管理员**：库中一个用户都没有时（`needsSetup`）直接显示「创建管理员账号」，
 * 第一个注册的用户即管理员。</p>
 *
 * <p>**注册入口按开关显隐**：自助注册开启时（或首次初始化）才显示「没有账号？去注册」；
 * 未开启时整个入口隐藏——账号由管理员在用户管理里创建。</p>
 *
 * <p>页面的 Logo 与系统名称来自基础配置（`GET /api/v1/system/branding`，匿名）。</p>
 */
export default function Login() {
  const { login, register, loginWithToken } = useAuth()
  const [loading, setLoading] = useState(false)
  const [status, setStatus] = useState<SetupStatus | null>(null)
  const [registerMode, setRegisterMode] = useState(false)
  /** 二步验证（H-5）：账号开启后，登录需补一次性验证码 */
  const [totpRequired, setTotpRequired] = useState(false)
  const [branding, setBranding] = useState<Branding>({ name: 'hermitix-orbit', logo: '', welcome: '' })
  /** 已启用的登录方式（SSO）：登录页按钮 */
  const [providers, setProviders] = useState<LoginProvider[]>([])
  /** LDAP 就地登录的弹窗（CREDENTIAL 类登录方式） */
  const [credentialProvider, setCredentialProvider] = useState<LoginProvider | null>(null)

  // 拉取初始化状态：首次部署默认进「创建管理员」，否则进登录
  useEffect(() => {
    http
      .get<SetupStatus>('/api/v1/auth/setup')
      .then((s) => {
        setStatus(s)
        setRegisterMode(s.needsSetup)
      })
      .catch(() => setStatus({ needsSetup: false, registrationEnabled: false }))
    http
      .get<Branding>('/api/v1/system/branding')
      .then(setBranding)
      .catch(() => undefined)
    // 已启用的登录方式（匿名可读，不含任何密钥）
    http
      .get<LoginProvider[]>('/api/v1/auth/providers')
      .then((rows) => setProviders(rows ?? []))
      .catch(() => setProviders([]))
  }, [])

  const setup = status?.needsSetup === true
  /** 自助注册是否可用：初始化阶段（无用户）始终可用；此后由管理员开关决定 */
  const registrationOpen = setup || status?.registrationEnabled === true
  /** 是否显示注册视图：未开放时一律是登录视图（入口也隐藏） */
  const showRegister = registerMode && registrationOpen

  async function onFinish(values: { username: string; password: string; nickname?: string; totpCode?: string }) {    setLoading(true)
    try {
      if (showRegister) {
        await register(values.username, values.password, values.nickname)
      } else {
        const result = await login(values.username, values.password, values.totpCode)
        // 二步验证（H-5）：口令对但还差一次性验证码 → 展开验证码输入，等用户补码再登
        if (result?.totpRequired) {
          setTotpRequired(true)
          message.info('账号已开启二步验证，请输入认证器 App 的一次性验证码')
          return
        }
      }
    } catch (error) {
      const fallback = showRegister ? '注册失败，请稍后重试' : '登录失败，请稍后重试'
      showError(error instanceof ApiError ? error : new Error(fallback))
    } finally {
      setLoading(false)
    }
  }

  /** LDAP / AD 等「就地填账号密码」的登录方式：后端 bind 校验后直接回令牌。 */
  async function onCredentialLogin(values: { username: string; password: string }) {
    if (!credentialProvider) {
      return
    }
    setLoading(true)
    try {
      const result = await http.post<{ accessToken: string }>(
        `/api/v1/auth/sso/${credentialProvider.id}/ldap`, values)
      await loginWithToken(result.accessToken)
    } catch (error) {
      showError(error instanceof ApiError ? error : new Error('登录失败，请稍后重试'))
    } finally {
      setLoading(false)
    }
  }

  /** 点登录方式按钮：跳转型交给后端 302；凭据型弹小窗。 */
  function startSso(provider: LoginProvider) {
    if (provider.mode === 'CREDENTIAL') {
      setCredentialProvider(provider)
      return
    }
    window.location.href = `/api/v1/auth/sso/${provider.id}/authorize`
  }

  return (
    <div style={{ display: 'flex', justifyContent: 'center', alignItems: 'center', minHeight: '100vh' }}>
      <Card style={{ width: 380 }}>
        <div style={{ textAlign: 'center', marginBottom: 16 }}>
          {branding.logo && (
            <img
              src={branding.logo}
              alt="logo"
              style={{ height: 48, marginBottom: 8, objectFit: 'contain' }}
            />
          )}
          <Typography.Title level={4} style={{ margin: 0 }}>
            {branding.name}
          </Typography.Title>
        </div>
        <Typography.Paragraph type="secondary" style={{ textAlign: 'center', marginBottom: 20 }}>
          {setup ? '首次使用，请创建管理员账号' : showRegister ? '注册账号' : '请登录'}
        </Typography.Paragraph>
        <Form layout="vertical" onFinish={onFinish} requiredMark={false}>
          <Form.Item name="username" label="用户名" rules={[{ required: true, message: '请输入用户名' }]}>
            <Input autoFocus autoComplete="username" />
          </Form.Item>
          {showRegister && (
            <Form.Item name="nickname" label="昵称">
              <Input autoComplete="nickname" />
            </Form.Item>
          )}
          <Form.Item name="password" label="密码" rules={[{ required: true, message: '请输入密码' }]}>
            <Input.Password autoComplete={showRegister ? 'new-password' : 'current-password'} />
          </Form.Item>
          {totpRequired && !showRegister && (
            <Form.Item name="totpCode" label="二步验证码"
              rules={[{ required: true, message: '请输入认证器 App 的 6 位验证码' }]}>
              <Input autoFocus inputMode="numeric" maxLength={6} placeholder="6 位数字" />
            </Form.Item>
          )}
          <Button type="primary" htmlType="submit" block loading={loading}>
            {setup ? '创建管理员账号' : showRegister ? '注册' : '登录'}
          </Button>
        </Form>
        {/* 注册入口仅在自助注册开启时出现（首次初始化除外） */}
        {!setup && registrationOpen && (
          <div style={{ textAlign: 'center', marginTop: 12 }}>
            <Typography.Link onClick={() => setRegisterMode((value) => !value)}>
              {showRegister ? '已有账号？去登录' : '没有账号？去注册'}
            </Typography.Link>
          </div>
        )}
        {/* 第三方 / 企业登录方式（在「系统设置 › 登录方式」里配置；只显示已启用的） */}
        {!setup && providers.length > 0 && (
          <>
            <Divider plain style={{ color: '#bbb', fontSize: 12, margin: '16px 0 12px' }}>或</Divider>
            <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
              {providers.map((provider) => (
                <Button key={provider.id} block onClick={() => startSso(provider)}>
                  {`使用 ${provider.name} 登录`}
                </Button>
              ))}
            </Space>
          </>
        )}
      </Card>

      {/* 凭据型登录方式（LDAP / AD）：就地填账号密码 */}
      <Modal
        title={credentialProvider ? `使用 ${credentialProvider.name} 登录` : ''}
        open={Boolean(credentialProvider)} onCancel={() => setCredentialProvider(null)}
        footer={null} destroyOnHidden
      >
        <Form layout="vertical" onFinish={onCredentialLogin} requiredMark={false}>
          <Form.Item name="username" label="账号" rules={[{ required: true, message: '请输入账号' }]}>
            <Input autoFocus autoComplete="username" />
          </Form.Item>
          <Form.Item name="password" label="密码" rules={[{ required: true, message: '请输入密码' }]}>
            <Input.Password autoComplete="current-password" />
          </Form.Item>
          <Button type="primary" htmlType="submit" block loading={loading}>登录</Button>
        </Form>
      </Modal>
    </div>
  )
}
