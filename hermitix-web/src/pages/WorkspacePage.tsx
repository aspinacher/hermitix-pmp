/**
 * WorkspacePage.tsx —— 受保护的工作台首页（原型 m01-22 对应生产实现，FR-M01/AUTH-01）。
 *
 * 本页在会话有效时才可渲染（路由壳 fail-closed 兜底）。保留 BASE-03 骨架已交付的两项
 * 能力：后端健康检查与工作台布局自定义（FR-M30），并补登出入口与当前用户展示。
 *
 * 面板真实内容口径（2026-12-08 治理批）：「我的待办」面板接 FR-M28 审批中心真源
 * （M06 设计基线＋M26 变更＋M07 发布放行），不再显示「随 MGMT-09 切片注册」——
 * 该切片已交付，占位说明此时就是**说谎文案**。取数失败如实标记「暂不可用」，
 * 禁显示 0 冒充「无待办」（把故障说成事实）。
 *
 * 依赖注入纪律：面板内容渲染器在**页面层**组装（Workspace 组件保持与认证解耦，
 * 可在无会话上下文中独立渲染与测试）。
 */

import { Alert, Button, Card, Space, Tag, Typography } from 'antd';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { pendingApprovals } from '../approvals/approvals.api';
import { Link } from 'react-router-dom';
import Workspace from '../layout/Workspace';
import { WORKSPACE_PANELS } from '../layout/workspacePanels';
import type { PanelDefinition } from '../layout/layout.model';

type HealthState = 'idle' | 'checking' | 'up' | 'down';

export default function WorkspacePage(): React.JSX.Element {
  const { username, token, logout } = useAuth();
  const [health, setHealth] = useState<HealthState>('idle');
  const [todoCount, setTodoCount] = useState<number | null>(null);
  const [todoFailed, setTodoFailed] = useState(false);

  const reloadTodo = useCallback(async () => {
    if (!token) {
      setTodoCount(null);
      return;
    }
    try {
      setTodoCount((await pendingApprovals(token)).length);
      setTodoFailed(false);
    } catch {
      setTodoCount(null);
      setTodoFailed(true);
    }
  }, [token]);

  useEffect(() => {
    void reloadTodo();
  }, [reloadTodo]);

  const panels = useMemo<readonly PanelDefinition[]>(
    () =>
      WORKSPACE_PANELS.map((panel) =>
        panel.id === 'my-todo'
          ? {
              ...panel,
              render: () => (
                <p className="ws-panel-ph">
                  {todoFailed ? (
                    '待办计数暂不可用（后端未响应或会话失效）'
                  ) : todoCount === null ? (
                    '待办计数加载中…'
                  ) : (
                    <>
                      跨域待审批{' '}
                      <b data-testid="ws-my-todo-count">{todoCount}</b> 项（M06 设计基线＋M26 变更＋M07
                      发布放行，计数与审批中心同源）
                      {todoCount > 0 && <Tag color="gold">有待办</Tag>}
                    </>
                  )}
                </p>
              ),
            }
          : panel,
      ),
    [todoCount, todoFailed],
  );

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
        <Space>
          <Link to="/settings/my-permissions" className="ws-nav-link">
            我的权限
          </Link>
          <Link to="/projects" className="ws-nav-link">
            项目管理
          </Link>
          <Link to="/portfolio" className="ws-nav-link">
            项目组合总览
          </Link>
          <Link to="/approvals" className="ws-nav-link">
            我的审批
          </Link>
          <Button aria-label="登出" onClick={() => void logout()}>
            登出
          </Button>
        </Space>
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
      <Workspace panels={panels} />
    </main>
  );
}
