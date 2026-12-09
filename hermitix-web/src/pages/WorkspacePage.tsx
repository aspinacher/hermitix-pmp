/**
 * WorkspacePage.tsx —— 受保护的工作台首页（原型 m01-22 对应生产实现，FR-M01/AUTH-01）。
 *
 * 本页在会话有效时才可渲染（路由壳 fail-closed 兜底）。保留 BASE-03 骨架已交付的两项
 * 能力：后端健康检查与工作台布局自定义（FR-M30），并补登出入口与当前用户展示。
 */

import { Alert, Button, Card, Space, Tag, Typography } from 'antd';
import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import Workspace from '../layout/Workspace';

type HealthState = 'idle' | 'checking' | 'up' | 'down';

export default function WorkspacePage(): React.JSX.Element {
  const { username, logout } = useAuth();
  const [health, setHealth] = useState<HealthState>('idle');

  async function checkHealth(): Promise<void> {
    setHealth('checking');
    try {
      const response = await fetch('/actuator/health', {
        headers: { Accept: 'application/json' },
      });
      const body = (await response.json()) as { status?: string };
      setHealth(response.ok && body.status === 'UP' ? 'up' : 'down');
    } catch {
      setHealth('down');
    }
  }

  return (
    <main className="workspace">
      <section className="intro">
        <Tag color="blue">管理工作台</Tag>
        <Typography.Title>hermitix-pmp</Typography.Title>
        <Typography.Paragraph>
          管理轮与工具轮双轮一体。当前账号：<b>{username ?? '未知'}</b>
        </Typography.Paragraph>
        {/* aria-label 固定可访问名（antd 对中文按钮自动插空格） */}
        <Button aria-label="登出" onClick={() => void logout()}>登出</Button>
      </section>

      <Card title="运行基线" variant="borderless">
        <Space orientation="vertical" size="large" className="baseline">
          <Space wrap>
            <Tag>Java 25</Tag>
            <Tag>React 19</Tag>
            <Tag>antd 6</Tag>
            <Tag>模块化单体</Tag>
          </Space>
          <Button type="primary" loading={health === 'checking'} onClick={() => void checkHealth()}>
            检查后端健康状态
          </Button>
          {health === 'up' && (
            <Alert type="success" showIcon title="后端健康检查通过" />
          )}
          {health === 'down' && (
            <Alert
              type="error"
              showIcon
              title="后端健康检查失败"
              description="请确认后端已启动（dev 代理目标由 HERMITIX_BACKEND_ORIGIN 指定），且 HERMITIX_TMP_DIR 指向可写工作目录。"
            />
          )}
        </Space>
      </Card>

      <Typography.Title level={4} style={{ marginTop: 32 }}>
        工作台布局自定义（FR-M30）
      </Typography.Title>
      <Typography.Paragraph>
        面板可拖拽换位与缩放，布局偏好按断点分别持久化；编辑态支持保存／恢复／重置。
      </Typography.Paragraph>
      <Workspace />
    </main>
  );
}
