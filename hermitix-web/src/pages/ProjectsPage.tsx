/**
 * ProjectsPage.tsx —— 「项目管理」页（原型 m01-05 / FR-M01）。
 *
 * 契约：组织维度项目列表＋条目裁剪（**非成员不见项目**：条目与计数同时裁剪，fail-closed，
 * 由后端按成员身份过滤；前端不自行过滤也不补偿计数）。
 *
 * 页面口径：
 *   - 表格列取后端有真源的字段：项目名/编号/组织/负责人/成员数/状态。
 *   - 原型另有「创建时间」列，但后端 Project 记录无 createdAt 字段——**禁编造日期**，
 *     该列待后端补真源后再接。
 *   - 下钻抽屉展示项目空间视图（成员清单）；非成员与不存在统一 404，前端原样透传。
 */

import { Alert, Button, Card, Descriptions, Drawer, Empty, Space, Spin, Table, Tag, Typography } from 'antd';
import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { AuthError, AuthNetworkError } from '../auth/auth.contracts';
import { useAuth } from '../auth/AuthProvider';
import {
  projectSpace,
  visibleProjects,
  type ProjectRow,
  type ProjectSpace as ProjectSpaceView,
} from '../orgs/orgs.api';

export default function ProjectsPage(): React.JSX.Element {
  const { token } = useAuth();
  const [rows, setRows] = useState<ProjectRow[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [drill, setDrill] = useState<ProjectSpaceView | null>(null);
  const [drillLoading, setDrillLoading] = useState(false);
  const [drillError, setDrillError] = useState<string | null>(null);

  const reload = useCallback(async () => {
    if (!token) {
      setRows([]);
      setLoading(false);
      return;
    }
    setLoading(true);
    setError(null);
    try {
      setRows(await visibleProjects(token));
    } catch (cause: unknown) {
      setError(
        cause instanceof AuthError || cause instanceof AuthNetworkError
          ? cause.message
          : '加载项目列表失败，请稍后重试',
      );
    } finally {
      setLoading(false);
    }
  }, [token]);

  useEffect(() => {
    void reload();
  }, [reload]);

  const openDrill = useCallback(
    async (row: ProjectRow) => {
      if (!token) {
        return;
      }
      setDrill({ code: row.code, name: row.name, owner: row.owner, members: [] });
      setDrillLoading(true);
      setDrillError(null);
      try {
        setDrill(await projectSpace(token, row.code));
      } catch (cause: unknown) {
        setDrillError(
          cause instanceof AuthError || cause instanceof AuthNetworkError
            ? cause.message
            : '加载项目空间失败，请稍后重试',
        );
      } finally {
        setDrillLoading(false);
      }
    },
    [token],
  );

  return (
    <main className="projects-page">
      <header className="page-head">
        <Typography.Title level={3}>项目管理</Typography.Title>
        <Typography.Paragraph type="secondary">
          组织维度项目列表；非成员不见项目（条目与计数同时裁剪，fail-closed）。
        </Typography.Paragraph>
      </header>

      {error && (
        <Alert
          type="error"
          showIcon
          title={error}
          closable
          onClose={() => setError(null)}
          className="projects-error"
        />
      )}

      <Space className="projects-toolbar">
        <Button onClick={() => void reload()} loading={loading}>
          刷新
        </Button>
        <span className="dim">共 {rows.length} 个可见项目</span>
      </Space>

      <Card variant="borderless">
        {rows.length === 0 && !loading ? (
          <Empty description="暂无可见项目" />
        ) : (
          <Table<ProjectRow>
            rowKey={(row) => row.code}
            dataSource={rows}
            loading={loading}
            pagination={false}
            columns={[
              { title: '项目', dataIndex: 'name', key: 'name' },
              { title: '编号', dataIndex: 'code', key: 'code' },
              { title: '组织', dataIndex: 'orgCode', key: 'orgCode' },
              { title: '负责人', dataIndex: 'owner', key: 'owner' },
              { title: '成员数', dataIndex: 'memberCount', key: 'memberCount' },
              {
                title: '状态',
                dataIndex: 'status',
                key: 'status',
                render: (value: string) => <Tag>{value}</Tag>,
              },
              {
                title: '操作',
                key: 'actions',
                render: (_value: unknown, row: ProjectRow) => (
                  <Space size="small">
                    <Button
                      size="small"
                      aria-label={`查看 ${row.code}`}
                      onClick={() => void openDrill(row)}
                    >
                      查看
                    </Button>
                    <Link to={`/projects/members?project=${row.code}`} className="ws-nav-link">
                      成员
                    </Link>
                  </Space>
                ),
              },
            ]}
          />
        )}
      </Card>

      <Drawer
        title="项目空间"
        open={drill !== null}
        onClose={() => setDrill(null)}
        width={480}
      >
        {drillError && (
          <Alert type="error" showIcon title={drillError} className="projects-error" />
        )}
        <Spin spinning={drillLoading}>
        <Descriptions column={1} size="small">
          <Descriptions.Item label="项目">{drill?.name ?? ''}</Descriptions.Item>
          <Descriptions.Item label="编号">{drill?.code ?? ''}</Descriptions.Item>
          <Descriptions.Item label="负责人">{drill?.owner ?? ''}</Descriptions.Item>
          <Descriptions.Item label="成员">
            {drill && drill.members.length > 0 ? drill.members.join('、') : '—'}
          </Descriptions.Item>
        </Descriptions>
        </Spin>
      </Drawer>
    </main>
  );
}
