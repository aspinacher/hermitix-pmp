/**
 * MembersPage.tsx —— 「项目成员」页（原型 m01-07 / FR-M02）。
 *
 * 契约：项目成员增删＋角色分配入口；移出后该成员空间访问即拒（fail-closed）。
 *
 * 页面口径：
 *   - 表格列取后端有真源的字段：账号、加入时间（joinedAt）、状态（在册／已退出）。
 *   - 原型另有「成员姓名」「角色」两列，但后端只有账号，且 M02 成员角色落地**丢弃
 *     projectCode**（角色按用户全局生效，非项目维度）——**禁在前端编造**角色。
 *   - 移出为真动作：以服务端返回为准再刷新列表（禁乐观删除——移出即空间访问拒绝）。
 *   - 「添加成员」需角色码：原型列的角色名与 M02 角色码不同域，本页用后端既有角色码
 *     （PROJECT_MEMBER 等）直填，禁自行造角色字典。
 */

import { Alert, Button, Card, Empty, Input, Select, Space, Table, Tag, Typography } from 'antd';
import { useCallback, useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { AuthError, AuthNetworkError } from '../auth/auth.contracts';
import { useAuth } from '../auth/AuthProvider';
import { visibleProjects, type ProjectRow } from '../orgs/orgs.api';
import {
  addMember,
  leaveMember,
  memberList,
  type MemberDetail,
} from '../members/members.api';

/** 角色码选项（M02 既有角色码；禁自造角色字典） */
const ROLE_OPTIONS: ReadonlyArray<{ value: string; label: string }> = [
  { value: 'PROJECT_MEMBER', label: '项目成员' },
  { value: 'PROJECT_MANAGER', label: '项目负责人' },
  { value: 'qa-member', label: '测试成员' },
];

export default function MembersPage(): React.JSX.Element {
  const { token } = useAuth();
  const [params, setParams] = useSearchParams();
  const [projects, setProjects] = useState<ProjectRow[]>([]);
  const [code, setCode] = useState(params.get('project') ?? '');
  const [members, setMembers] = useState<MemberDetail[]>([]);
  const [projectName, setProjectName] = useState('');
  const [owner, setOwner] = useState('');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [newUser, setNewUser] = useState('');
  const [newRole, setNewRole] = useState<string>('PROJECT_MEMBER');
  const [acting, setActing] = useState(false);

  const reloadProjects = useCallback(async () => {
    if (!token) {
      return;
    }
    try {
      setProjects(await visibleProjects(token));
    } catch {
      // 项目选择器取数失败不阻断页面（下方成员区另行报错）
    }
  }, [token]);

  useEffect(() => {
    void reloadProjects();
  }, [reloadProjects]);

  const reloadMembers = useCallback(async () => {
    if (!token || code.length === 0) {
      setMembers([]);
      return;
    }
    setLoading(true);
    setError(null);
    try {
      const view = await memberList(token, code);
      setMembers([...view.members]);
      setProjectName(view.name);
      setOwner(view.owner);
    } catch (cause: unknown) {
      setMembers([]);
      setError(
        cause instanceof AuthError || cause instanceof AuthNetworkError
          ? cause.message
          : '加载项目成员失败，请稍后重试',
      );
    } finally {
      setLoading(false);
    }
  }, [token, code]);

  useEffect(() => {
    void reloadMembers();
  }, [reloadMembers]);

  async function runAdd(): Promise<void> {
    if (!token || code.length === 0) {
      return;
    }
    if (newUser.trim().length === 0) {
      setError('成员账号必填');
      return;
    }
    setActing(true);
    setError(null);
    try {
      await addMember(token, code, newUser.trim(), newRole);
      setNewUser('');
      await reloadMembers();
    } catch (cause: unknown) {
      setError(
        cause instanceof AuthError || cause instanceof AuthNetworkError
          ? cause.message
          : '添加成员失败，请稍后重试',
      );
    } finally {
      setActing(false);
    }
  }

  async function runLeave(username: string): Promise<void> {
    if (!token || code.length === 0) {
      return;
    }
    setActing(true);
    setError(null);
    try {
      await leaveMember(token, code, username);
      await reloadMembers();
    } catch (cause: unknown) {
      setError(
        cause instanceof AuthError || cause instanceof AuthNetworkError
          ? cause.message
          : '移出成员失败，请稍后重试',
      );
    } finally {
      setActing(false);
    }
  }

  return (
    <main className="members-page">
      <header className="page-head">
        <Typography.Title level={3}>项目成员</Typography.Title>
        <Typography.Paragraph type="secondary">
          项目成员增删；移出后该成员空间访问即拒（fail-closed）。
        </Typography.Paragraph>
      </header>

      {error && (
        <Alert
          type="error"
          showIcon
          title={error}
          closable
          onClose={() => setError(null)}
          className="members-error"
        />
      )}

      <Space className="members-toolbar" wrap>
        <span>项目</span>
        <Select
          value={code.length > 0 ? code : undefined}
          placeholder="选择项目"
          aria-label="项目"
          style={{ width: 220 }}
          options={projects.map((project) => ({ value: project.code, label: project.name }))}
          onChange={(value) => {
            setCode(value);
            setParams({ project: value });
          }}
        />
        <Input
          aria-label="成员账号"
          placeholder="成员账号"
          value={newUser}
          style={{ width: 160 }}
          onChange={(event) => setNewUser(event.target.value)}
        />
        <Select
          value={newRole}
          aria-label="角色码"
          style={{ width: 160 }}
          options={ROLE_OPTIONS.map((option) => ({ value: option.value, label: option.label }))}
          onChange={(value) => setNewRole(value)}
        />
        <Button type="primary" loading={acting} onClick={() => void runAdd()}>
          添加成员
        </Button>
        <Button onClick={() => void reloadMembers()} loading={loading}>
          刷新
        </Button>
      </Space>

      <Card variant="borderless">
        {code.length === 0 ? (
          <Empty description="请先选择项目" />
        ) : members.length === 0 && !loading ? (
          <Empty description="该项目暂无成员记录" />
        ) : (
          <Table<MemberDetail>
            rowKey={(row) => row.username}
            dataSource={members}
            loading={loading}
            pagination={false}
            columns={[
              { title: '账号', dataIndex: 'username', key: 'username' },
              {
                title: '加入时间',
                dataIndex: 'joinedAt',
                key: 'joinedAt',
                render: (value: string | null) => value ?? '—',
              },
              {
                title: '状态',
                dataIndex: 'active',
                key: 'active',
                render: (value: boolean) =>
                  value ? <Tag color="success">在册</Tag> : <Tag>已退出</Tag>,
              },
              {
                title: '角色',
                dataIndex: 'roleCodes',
                key: 'roleCodes',
                render: (value: readonly string[]) =>
                  value.length > 0 ? (
                    <Space size={[4, 4]} wrap>
                      {value.map((roleCode) => (
                        <Tag key={roleCode} color="blue">
                          {roleCode}
                        </Tag>
                      ))}
                    </Space>
                  ) : (
                    <span>—</span>
                  ),
              },
              {
                title: '操作',
                key: 'actions',
                render: (_value: unknown, row: MemberDetail) => (
                  <Button
                    size="small"
                    aria-label={`移出 ${row.username}`}
                    disabled={acting || !row.active}
                    onClick={() => void runLeave(row.username)}
                  >
                    移出
                  </Button>
                ),
              },
            ]}
          />
        )}
      </Card>

      <Typography.Paragraph type="secondary" className="members-note">
        {projectName.length > 0 && `当前项目：${projectName}（负责人 ${owner}）。`}
        角色为该成员在**本项目**的有效分配（M02 真源，项目维度口径）；无分配显示「—」。
      </Typography.Paragraph>
    </main>
  );
}
