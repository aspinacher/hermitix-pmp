/**
 * MyPermissionsPage.tsx —— 「我的权限」页（原型 m02-03 / FR-M02）。
 *
 * 契约：我的权限自证视图——当前账号生效权限与目录一致（FR-M02 验收点①：目录真源归一）。
 *
 * 页面口径：
 *   - 视图口径：默认**全量**（该账号在所有项目的分配＋全局分配）；选项目后切**项目视图**
 *     （该项目分配＋全局分配，禁跨项目可见）。
 *   - 「当前角色」取生效权限的来源角色（viaRole）去重集合——后端无单值角色字段，
 *     禁自造角色汇总口径。
 *   - 「自证时间」用**客户端查询时刻**并明确标注（后端无自证时间戳字段，
 *     禁把客户端时刻冒充服务端自证时间）。
 *   - 「一致性」直接用后端 `consistentWithCatalog`（目录与我的权限一致）。
 */

import { Alert, Button, Card, Descriptions, Empty, Select, Space, Table, Tag, Typography } from 'antd';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { AuthError, AuthNetworkError } from '../auth/auth.contracts';
import { useAuth } from '../auth/AuthProvider';
import { myPermissions, type EffectivePermissionRow } from '../access/access.api';
import { visibleProjects, type ProjectRow } from '../orgs/orgs.api';

export default function MyPermissionsPage(): React.JSX.Element {
  const { token, username } = useAuth();
  const [projects, setProjects] = useState<ProjectRow[]>([]);
  const [projectCode, setProjectCode] = useState('');
  const [items, setItems] = useState<EffectivePermissionRow[]>([]);
  const [consistent, setConsistent] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [verifiedAt, setVerifiedAt] = useState<string>('');

  useEffect(() => {
    if (!token) {
      return;
    }
    void visibleProjects(token)
      .then(setProjects)
      .catch(() => {
        // 项目选择器取数失败不阻断页面（下方权限区另行报错）
      });
  }, [token]);

  const reload = useCallback(async () => {
    if (!token) {
      setItems([]);
      setLoading(false);
      return;
    }
    setLoading(true);
    setError(null);
    try {
      const view = await myPermissions(token, projectCode.length > 0 ? projectCode : undefined);
      setItems([...view.items]);
      setConsistent(view.consistentWithCatalog);
      setVerifiedAt(new Date().toISOString());
    } catch (cause: unknown) {
      setItems([]);
      setError(
        cause instanceof AuthError || cause instanceof AuthNetworkError
          ? cause.message
          : '加载我的权限失败，请稍后重试',
      );
    } finally {
      setLoading(false);
    }
  }, [token, projectCode]);

  useEffect(() => {
    void reload();
  }, [reload]);

  const roles = useMemo(
    () => Array.from(new Set(items.map((item) => item.viaRole))).filter((role) => role.length > 0),
    [items],
  );

  return (
    <main className="permissions-page">
      <header className="page-head">
        <Typography.Title level={3}>我的权限</Typography.Title>
        <Typography.Paragraph type="secondary">
          我的权限自证视图：当前账号生效权限与目录一致（FR-M02 验收点①）。
        </Typography.Paragraph>
      </header>

      {error && (
        <Alert
          type="error"
          showIcon
          title={error}
          closable
          onClose={() => setError(null)}
          className="permissions-error"
        />
      )}

      <Space className="permissions-toolbar" wrap>
        <span>视图范围</span>
        <Select
          value={projectCode.length > 0 ? projectCode : 'ALL'}
          aria-label="视图范围"
          style={{ width: 220 }}
          options={[
            { value: 'ALL', label: '全部项目（全量视图）' },
            ...projects.map((project) => ({ value: project.code, label: project.name })),
          ]}
          onChange={(value) => setProjectCode(value === 'ALL' ? '' : value)}
        />
        <Button onClick={() => void reload()} loading={loading}>
          刷新自证
        </Button>
      </Space>

      <Card variant="borderless" className="permissions-summary">
        <Descriptions column={2} size="small">
          <Descriptions.Item label="账号">{username ?? '—'}</Descriptions.Item>
          <Descriptions.Item label="当前角色">
            {roles.length > 0 ? roles.join('、') : '—'}
          </Descriptions.Item>
          <Descriptions.Item label="生效权限点数">{items.length}</Descriptions.Item>
          <Descriptions.Item label="权限真源">M02 权限点目录（单一真源）</Descriptions.Item>
          <Descriptions.Item label="目录一致性">
            {consistent ? (
              <Tag color="success">与目录一致</Tag>
            ) : (
              <Tag>待核验</Tag>
            )}
          </Descriptions.Item>
          <Descriptions.Item label="自证时间（客户端查询时刻）">
            {verifiedAt.length > 0 ? verifiedAt : '—'}
          </Descriptions.Item>
        </Descriptions>
      </Card>

      <Card variant="borderless">
        {items.length === 0 && !loading ? (
          <Empty description="暂无生效权限" />
        ) : (
          <Table<EffectivePermissionRow>
            rowKey={(row) => row.permission}
            dataSource={items}
            loading={loading}
            pagination={false}
            columns={[
              { title: '权限点', dataIndex: 'permission', key: 'permission' },
              { title: '模块', dataIndex: 'module', key: 'module' },
              { title: '动作', dataIndex: 'action', key: 'action' },
              {
                title: '数据范围',
                dataIndex: 'scope',
                key: 'scope',
                render: (value: string) => <Tag>{value}</Tag>,
              },
              { title: '来源角色', dataIndex: 'viaRole', key: 'viaRole' },
            ]}
          />
        )}
      </Card>

      <Typography.Paragraph type="secondary" className="permissions-note">
        视图范围默认全量（所有项目分配＋全局分配）；选定项目后只含该项目分配＋全局分配（禁跨项目可见）。
      </Typography.Paragraph>
    </main>
  );
}
