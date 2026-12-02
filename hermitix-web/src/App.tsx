import { Alert, Button, Card, Space, Tag, Typography } from 'antd';
import { useState } from 'react';
import Workspace from './layout/Workspace';

type HealthState = 'idle' | 'checking' | 'up' | 'down';

export default function App() {
  const [health, setHealth] = useState<HealthState>('idle');

  async function checkHealth() {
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
        <Tag color="blue">BASE-03 工程骨架</Tag>
        <Typography.Title>hermitix-pmp</Typography.Title>
        <Typography.Paragraph>
          管理轮与工具轮双轮一体。当前仅提供可构建、可测试的前后端工程底座，业务功能尚未交付。
        </Typography.Paragraph>
      </section>

      <Card title="运行基线" variant="borderless">
        <Space orientation="vertical" size="large" className="baseline">
          <Space wrap>
            <Tag>Java 25</Tag>
            <Tag>React 19</Tag>
            <Tag>antd 6</Tag>
            <Tag>模块化单体</Tag>
          </Space>
          <Button type="primary" loading={health === 'checking'} onClick={checkHealth}>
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
