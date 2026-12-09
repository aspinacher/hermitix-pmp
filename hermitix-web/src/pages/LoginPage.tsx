/**
 * LoginPage.tsx —— 登录页（原型 m01-01 / FR-M01）。
 *
 * 字段与原型一致：账号 account／口令 password／动态口令（TOTP 6 位）。
 * 验收口径（FR-M01）：登录失败留风控记录并计数（后端行为）；登出立即使服务端会话失效。
 * 错误提示一律取服务端统一文案（防枚举：禁前端自行区分账号不存在/口令错/动态口令错）。
 *
 * 回跳口径：登录成功后回到来源路由（?redirect=，由受保护入口写入），无来源落首页；
 * 已登录用户访问本页直接回首页（禁重复登录页停留）。
 */

import { Alert, Button, Card, Form, Input, Space, Typography } from 'antd';
import { useState } from 'react';
import { Navigate, useNavigate, useSearchParams } from 'react-router-dom';
import { useAuth } from '../auth/AuthProvider';

interface LoginFormValues {
  readonly username: string;
  readonly password: string;
  readonly totp: string;
}

export default function LoginPage(): React.JSX.Element {
  const { login, error, clearError, status } = useAuth();
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const [submitting, setSubmitting] = useState(false);

  // 已登录用户不重复停留在登录页
  if (status === 'authenticated') {
    return <Navigate to="/w/home" replace />;
  }

  async function submit(values: LoginFormValues): Promise<void> {
    setSubmitting(true);
    try {
      await login(values);
      const redirect = params.get('redirect');
      // 回跳目标限本站相对路径（禁外链跳转——开放重定向风险）
      const target = redirect && redirect.startsWith('/') && !redirect.startsWith('//') ? redirect : '/w/home';
      navigate(target, { replace: true });
    } catch {
      // 失败原因已由 AuthProvider 统一落入 error（服务端统一文案），此处不重复拼装
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <main className="login-page">
      {/* 标题用真 h1（antd Card title 渲染为 div，无 heading 语义；原型 m01-01 亦为 h1） */}
      <Card className="login-card" title={<h1 className="login-title">登录 hermitix orbit</h1>}>
        <Typography.Paragraph type="secondary">
          双轮一体 · 项目全生命周期实施管理平台
        </Typography.Paragraph>
        {error && (
          <Alert
            type="error"
            showIcon
            title={error}
            closable
            onClose={clearError}
            className="login-error"
          />
        )}
        <Form<LoginFormValues> layout="vertical" onFinish={submit}>
          <Form.Item
            label="账号"
            name="username"
            rules={[{ required: true, message: '请输入账号' }]}
          >
            <Input placeholder="请输入账号" autoComplete="username" />
          </Form.Item>
          <Form.Item
            label="口令"
            name="password"
            rules={[{ required: true, message: '请输入口令' }]}
          >
            <Input.Password placeholder="请输入口令" autoComplete="current-password" />
          </Form.Item>
          <Form.Item
            label="动态口令（TOTP 6 位）"
            name="totp"
            rules={[
              { required: true, message: '请输入动态口令' },
              { pattern: /^\d{6}$/, message: '动态口令为 6 位数字' },
            ]}
          >
            <Input placeholder="认证器当前 6 位码" maxLength={6} inputMode="numeric" />
          </Form.Item>
          <Space>
            {/* aria-label 固定可访问名（antd 对中文按钮自动插空格，显示仍为「登 录」） */}
            <Button type="primary" htmlType="submit" loading={submitting} aria-label="登录">
              登 录
            </Button>
          </Space>
        </Form>
      </Card>
    </main>
  );
}
