import { useState } from 'react'

import { Avatar, Button, Descriptions, Dropdown, Form, Input, Modal, Space, Typography, Upload, message } from 'antd'

import {

  ApartmentOutlined, ApiOutlined, BgColorsOutlined, DownOutlined, InfoCircleOutlined, LockOutlined,

  LogoutOutlined, QuestionCircleOutlined, SafetyOutlined, UploadOutlined, UserOutlined,

} from '@ant-design/icons'

import { GlobalOutlined } from '@ant-design/icons'
import { SUPPORTED_LANGUAGES, useLocale } from '../locale/LocaleContext'
import { useNavigate } from 'react-router-dom'

import { http } from '../api/http'

import { useAuth, type ProfileInput } from '../auth/AuthContext'

import { showError } from '@hermitix-orbit/plugin-ui'

import ThemeSettingsModal from './ThemeSettingsModal'



/** 头像大小上限（data URL 直接进库，不宜过大） */

const MAX_AVATAR_BYTES = 200 * 1024



/**

 * 右上角用户区：头像 + 昵称的下拉菜单（**个人资料 / 修改密码 / 二步验证 / 帮助 / 退出登录**）。

 *

 * <p>「个人中心」由此并入右上角，左侧导航不再有它。资料改动走 `PUT /api/v1/auth/profile`；

 * 改密走 `PUT /api/v1/auth/password`，成功后旧令牌失效，因此直接退出让用户重新登录。</p>

 *

 * <p>「帮助」（知识拓扑 / 接口清单 / 关于）原在顶栏是一个独立图标（问号），为让顶栏更紧凑，

 * 已收进这个**二级菜单**。</p>

 */

/** 秒 → 人读「运行时长」（天/小时/分）；取不到返回「—」。 */

function formatUptime(seconds: unknown): string {

  const total = Number(seconds)

  if (!Number.isFinite(total) || total < 0) {

    return '—'

  }

  const days = Math.floor(total / 86400)

  const hours = Math.floor((total % 86400) / 3600)

  const minutes = Math.floor((total % 3600) / 60)

  if (days > 0) {

    return `${days} 天 ${hours} 小时`

  }

  if (hours > 0) {

    return `${hours} 小时 ${minutes} 分`

  }

  return `${minutes} 分`

}



export default function UserMenu() {
  const { language, update: updateLanguage } = useLocale()
  const { user, logout, updateProfile } = useAuth()

  const navigate = useNavigate()

  const [profileOpen, setProfileOpen] = useState(false)

  const [passwordOpen, setPasswordOpen] = useState(false)

  // 关于：展示系统信息（版本 / 数据库 / 缓存 / 插件统计）

  const [aboutOpen, setAboutOpen] = useState(false)

  const [sysInfo, setSysInfo] = useState<Record<string, unknown> | null>(null)

  const [saving, setSaving] = useState(false)

  /** 头像（图片 URL 或 data URL），随资料表单一起提交 */

  const [avatar, setAvatar] = useState('')

  const [profileForm] = Form.useForm()

  const [passwordForm] = Form.useForm()

  // 二步验证（H-5 TOTP）

  const [totpOpen, setTotpOpen] = useState(false)

  /** 外观设置弹窗（S-232 P2：明暗模式 + 主色） */

  const [themeOpen, setThemeOpen] = useState(false)

  const [totp, setTotp] = useState<{ enabled: boolean; secret?: string; otpauthUrl?: string }>({ enabled: false })

  const [totpCode, setTotpCode] = useState('')

  const [totpBusy, setTotpBusy] = useState(false)



  /** 打开二步验证：拉一次状态（是否已开启）。 */

  async function openTotp() {

    setTotpCode('')

    try {

      const status = await http.get<{ enabled: boolean }>('/api/v1/auth/totp')

      setTotp({ enabled: status.enabled })

      setTotpOpen(true)

    } catch (cause) {

      showError(cause)

    }

  }



  /** 生成 / 重新生成密钥（尚未启用）：拿到 Base32 与 otpauth 链接去配对认证器。 */

  async function setupTotp() {

    setTotpBusy(true)

    try {

      const data = await http.post<{ secret: string; otpauthUrl: string }>('/api/v1/auth/totp/setup', {})

      setTotp((prev) => ({ ...prev, secret: data.secret, otpauthUrl: data.otpauthUrl }))

    } catch (cause) {

      showError(cause)

    } finally {

      setTotpBusy(false)

    }

  }



  async function enableTotp() {

    setTotpBusy(true)

    try {

      await http.post('/api/v1/auth/totp/enable', { code: totpCode })

      message.success('二步验证已开启')

      setTotp({ enabled: true })

      setTotpCode('')

      setTotpOpen(false)

    } catch (cause) {

      showError(cause)

    } finally {

      setTotpBusy(false)

    }

  }



  async function disableTotp() {

    setTotpBusy(true)

    try {

      await http.post('/api/v1/auth/totp/disable', { code: totpCode })

      message.success('二步验证已关闭')

      setTotp({ enabled: false })

      setTotpCode('')

      setTotpOpen(false)

    } catch (cause) {

      showError(cause)

    } finally {

      setTotpBusy(false)

    }

  }



  function openProfile() {

    profileForm.setFieldsValue({

      nickname: user?.nickname,

      email: user?.email,

      phone: user?.phone,

      department: user?.department,

    })

    setAvatar(user?.avatar ?? '')

    setProfileOpen(true)

  }



  async function submitProfile(values: ProfileInput) {

    setSaving(true)

    try {

      await updateProfile({ ...values, avatar })

      message.success('资料已更新')

      setProfileOpen(false)

    } catch (cause) {

      showError(cause)

    } finally {

      setSaving(false)

    }

  }



  async function submitPassword(values: { oldPassword: string; newPassword: string }) {

    setSaving(true)

    try {

      await http.put('/api/v1/auth/password', values)

      message.success('密码已修改，请用新密码重新登录')

      setPasswordOpen(false)

      logout()

    } catch (cause) {

      showError(cause)

    } finally {

      setSaving(false)

    }

  }



  /** 选本地图片 → 读成 data URL（不真正上传，故 beforeUpload 返回 false） */

  function beforeUpload(file: File) {

    if (!file.type.startsWith('image/')) {

      message.error('请选择图片文件')

      return Upload.LIST_IGNORE

    }

    if (file.size > MAX_AVATAR_BYTES) {

      message.error('头像图片请小于 200KB')

      return Upload.LIST_IGNORE

    }

    const reader = new FileReader()

    reader.onload = () => setAvatar(reader.result as string)

    reader.readAsDataURL(file)

    return false

  }



  /** 打开「关于」：拉一次系统信息（版本 / 数据库 / 缓存 / 插件统计） */

  async function openAbout() {

    setAboutOpen(true)

    try {

      setSysInfo(await http.get<Record<string, unknown>>('/api/v1/system/info'))

    } catch {

      setSysInfo(null)

    }

  }



  const items = [

    { key: 'profile', icon: <UserOutlined />, label: '个人资料' },

    { key: 'password', icon: <LockOutlined />, label: '修改密码' },

    { key: 'totp', icon: <SafetyOutlined />, label: '二步验证' },

    { key: 'theme', icon: <BgColorsOutlined />, label: '外观' },

    {
      key: 'language',
      icon: <GlobalOutlined />,
      label: `界面语言（${SUPPORTED_LANGUAGES.find((l) => l.code === language)?.label ?? language}）`,
      children: SUPPORTED_LANGUAGES.map((l) => ({
        key: `lang:${l.code}`,
        label: language === l.code ? `${l.label} ✓` : l.label,
      })),
    },

    { type: 'divider' as const },

    {

      key: 'help',

      icon: <QuestionCircleOutlined />,

      label: '帮助',

      children: [

        { key: 'topology', icon: <ApartmentOutlined />, label: '知识拓扑' },

        { key: 'apis', icon: <ApiOutlined />, label: '接口清单' },

        { key: 'about', icon: <InfoCircleOutlined />, label: '关于 hermitix-orbit' },

      ],

    },

    { type: 'divider' as const },

    { key: 'logout', icon: <LogoutOutlined />, label: '退出登录' },

  ]



  return (

    <>

      <Dropdown

        menu={{

          items,

          onClick: ({ key }) => {

            if (key === 'profile') {

              openProfile()

            } else if (key === 'password') {

              passwordForm.resetFields()

              setPasswordOpen(true)

            } else if (key === 'totp') {

              void openTotp()

            } else if (key === 'theme') {

              setThemeOpen(true)

            } else if (key.startsWith('lang:')) {

              updateLanguage(key.slice(5) as Parameters<typeof updateLanguage>[0])
            } else if (key === 'topology') {

              navigate('/settings/topology')

            } else if (key === 'apis') {

              navigate('/settings/apis')

            } else if (key === 'about') {

              void openAbout()

            } else if (key === 'logout') {

              logout()

            }

          },

        }}

      >

        <Space style={{ cursor: 'pointer' }}>

          <Avatar size="small" src={avatar || user?.avatar || undefined} icon={<UserOutlined />} />

          <Typography.Text>{user?.nickname ?? user?.username}</Typography.Text>

          <DownOutlined style={{ fontSize: 10 }} />

        </Space>

      </Dropdown>



      <Modal

        title="个人资料"

        open={profileOpen}

        onCancel={() => setProfileOpen(false)}

        confirmLoading={saving}

        onOk={() => profileForm.submit()}

        destroyOnHidden

      >

        <Form form={profileForm} layout="vertical" onFinish={submitProfile}>

          <Form.Item label="头像">

            <Space orientation="vertical" size={8}>

              {avatar && (

                <img src={avatar} alt="avatar" style={{ height: 48, width: 48, borderRadius: '50%', objectFit: 'cover' }} />

              )}

              <Space>

                <Upload beforeUpload={beforeUpload} showUploadList={false} accept="image/*">

                  <Button icon={<UploadOutlined />}>上传头像</Button>

                </Upload>

                {avatar && (

                  <Button type="link" onClick={() => setAvatar('')}>

                    清除

                  </Button>

                )}

              </Space>

            </Space>

          </Form.Item>

          <Form.Item label="用户名">

            <Input value={user?.username} disabled />

          </Form.Item>

          <Form.Item name="nickname" label="昵称">

            <Input />

          </Form.Item>

          <Form.Item name="email" label="邮箱" rules={[{ type: 'email', message: '邮箱格式不正确' }]}>

            <Input />

          </Form.Item>

          <Form.Item name="phone" label="手机号">

            <Input />

          </Form.Item>

          <Form.Item name="department" label="部门">

            <Input />

          </Form.Item>

        </Form>

      </Modal>



      <Modal

        title="修改密码"

        open={passwordOpen}

        onCancel={() => setPasswordOpen(false)}

        confirmLoading={saving}

        onOk={() => passwordForm.submit()}

        destroyOnHidden

      >

        <Form form={passwordForm} layout="vertical" onFinish={submitPassword}>

          <Form.Item name="oldPassword" label="原密码" rules={[{ required: true, message: '请输入原密码' }]}>

            <Input.Password autoComplete="current-password" />

          </Form.Item>

          <Form.Item

            name="newPassword"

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

          修改成功后需用新密码重新登录。

        </Typography.Text>

      </Modal>



      {/* 关于：版本 / 数据库 / 缓存 / 插件统计（原在顶栏「帮助中心」里，现随帮助一起收进用户下拉） */}

      <Modal

        title="关于 hermitix-orbit"

        open={aboutOpen}

        onCancel={() => setAboutOpen(false)}

        footer={<Button onClick={() => setAboutOpen(false)}>关闭</Button>}

      >

        <Space orientation="vertical" size={10} style={{ display: 'flex' }}>

          <Typography.Text>

            hermitix-orbit —— 插件化的全链路测试平台（极简自研内核 + Java jar 插件）。

          </Typography.Text>

          <Descriptions

            column={1}

            size="small"

            items={[

              { key: 'version', label: '版本', children: String(sysInfo?.version ?? '—') },

              { key: 'git', label: 'Git 提交', children: sysInfo?.gitCommit ? String(sysInfo.gitCommit) : '—' },

              { key: 'build', label: '构建时间', children: sysInfo?.buildTime ? String(sysInfo.buildTime) : '—' },

              { key: 'hash', label: '构建指纹', children: sysInfo?.buildHash ? String(sysInfo.buildHash).slice(0, 12) : '开发态（无 jar 指纹）' },

              { key: 'jdk', label: 'JDK', children: String(sysInfo?.jdkVersion ?? '—') },

              { key: 'jvm', label: 'JVM', children: String(sysInfo?.jvm ?? '—') },

              { key: 'os', label: '操作系统', children: String(sysInfo?.os ?? '—') },

              { key: 'db', label: '数据库', children: String(sysInfo?.database ?? '—') },

              { key: 'cache', label: '缓存', children: Boolean(sysInfo?.redisEnabled) ? 'Redis' : '进程内' },

              { key: 'uptime', label: '运行时长', children: formatUptime(sysInfo?.uptimeSec) },

              {

                key: 'plugins', label: '插件',

                children: sysInfo

                  ? `启用 ${(sysInfo.plugins as { enabled?: number })?.enabled ?? 0} / 共 ${(sysInfo.plugins as { total?: number })?.total ?? 0}`

                  : '—',

              },

            ]}

          />

          {Array.isArray(sysInfo?.pluginList) && (sysInfo.pluginList as unknown[]).length > 0 && (

            <Descriptions

              column={1}

              size="small"

              title="插件版本清单"

              items={(sysInfo.pluginList as { id?: string, name?: string, version?: string, enabled?: boolean }[]).map((plugin) => ({

                key: String(plugin.id),

                label: `${plugin.name ?? plugin.id}${plugin.enabled ? '' : '（已停用）'}`,

                children: String(plugin.version ?? '—'),

              }))}

            />

          )}

        </Space>

      </Modal>



      {/* 二步验证（H-5，TOTP）：口令之外再要一次性验证码 */}

      <Modal

        title="二步验证"

        open={totpOpen}

        onCancel={() => setTotpOpen(false)}

        footer={null}

        destroyOnHidden

      >

        <Space orientation="vertical" size={12} style={{ display: 'flex' }}>

          <Typography.Text type="secondary">

            开启后，登录时除密码外还需输入认证器 App（Google Authenticator / 1Password 等）的 6 位验证码。

            当前状态：<Typography.Text strong>{totp.enabled ? '已开启' : '未开启'}</Typography.Text>

          </Typography.Text>



          {!totp.enabled && !totp.secret && (

            <Button type="primary" block loading={totpBusy} onClick={() => void setupTotp()}>

              生成密钥

            </Button>

          )}



          {!totp.enabled && totp.secret && (

            <>

              <Typography.Paragraph style={{ marginBottom: 0 }}>

                在认证器里手动添加密钥（Base32），或用 App 扫下方链接：

              </Typography.Paragraph>

              <Input readOnly value={totp.secret} addonBefore="密钥" />

              <Input readOnly value={totp.otpauthUrl} addonBefore="链接" />

              <Space size={8}>

                <Input style={{ width: 180 }} placeholder="App 上的 6 位验证码" maxLength={6}

                  value={totpCode} onChange={(event) => setTotpCode(event.target.value)} />

                <Button type="primary" loading={totpBusy} disabled={totpCode.length !== 6}

                  onClick={() => void enableTotp()}>启用</Button>

              </Space>

            </>

          )}



          {totp.enabled && (

            <Space size={8}>

              <Input style={{ width: 180 }} placeholder="当前 6 位验证码（用于关闭）" maxLength={6}

                value={totpCode} onChange={(event) => setTotpCode(event.target.value)} />

              <Button danger loading={totpBusy} disabled={totpCode.length !== 6}

                onClick={() => void disableTotp()}>关闭二步验证</Button>

            </Space>

          )}

        </Space>

      </Modal>



      {/* 外观设置（明暗模式 + 主色）——受控打开：菜单项点击要能触发它 */}

      <ThemeSettingsModal open={themeOpen} onClose={() => setThemeOpen(false)} />

    </>

  )

}

