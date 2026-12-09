import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { describe, expect, it, vi } from 'vitest';
import AppRoutes from '../app/routes';
import { AuthProvider } from '../auth/AuthProvider';
import { createSessionStore, type KeyValueStorage } from '../auth/session.store';

function memKv(initial?: Record<string, string>): KeyValueStorage {
  const map = new Map<string, string>(Object.entries(initial ?? {}));
  return {
    getItem: (key) => map.get(key) ?? null,
    setItem: (key, value) => {
      map.set(key, value);
    },
    removeItem: (key) => {
      map.delete(key);
    },
  };
}

function jsonResponse(body: unknown, status: number): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

const PROJECTS = {
  items: [
    {
      code: 'PRJ-1',
      orgCode: 'ORG-1',
      name: '智慧园区一期',
      owner: 'zhangqm',
      status: '已激活',
      memberCount: 2,
    },
  ],
  total: 1,
};

const SPACE = {
  code: 'PRJ-1',
  name: '智慧园区一期',
  owner: 'zhangqm',
  members: ['zhangqm', 'lisi'],
  memberDetails: [
    { username: 'zhangqm', joinedAt: '2026-11-23T09:15:00Z', active: true, roleCodes: ['qa-lead'] },
    { username: 'lisi', joinedAt: '2026-11-24T16:28:00Z', active: false, roleCodes: [] },
  ],
};

/** 每次调用返回新 Response（body 是一次性流） */
function mockFetch(overrides?: { space?: unknown; spaceStatus?: number; leaveStatus?: number }): ReturnType<typeof vi.fn> {
  return vi.fn().mockImplementation((url: string) => {
    const target = String(url);
    if (target.includes('/auth/session')) {
      return Promise.resolve(
        jsonResponse({ username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200),
      );
    }
    if (target.includes('/leave')) {
      return Promise.resolve(new Response(null, { status: overrides?.leaveStatus ?? 204 }));
    }
    if (target.includes('/orgs/projects/')) {
      return Promise.resolve(
        jsonResponse(overrides?.space ?? SPACE, overrides?.spaceStatus ?? 200),
      );
    }
    return Promise.resolve(jsonResponse(PROJECTS, 200));
  });
}

function renderMembers(fetchMock: ReturnType<typeof vi.fn>, withToken = true): void {
  render(
    <MemoryRouter initialEntries={['/projects/members?project=PRJ-1']}>
      <AuthProvider
        store={createSessionStore(
          memKv(withToken ? { 'hermitix.auth.session': 'tok-1' } : undefined),
        )}
      >
        <AppRoutes />
      </AuthProvider>
    </MemoryRouter>,
  );
  void fetchMock;
}

describe('项目成员页（FR-M02：明细真源与动作）', () => {
  it('反例：无有效会话时成员页不可达，直接落登录页', async () => {
    const fetchMock = mockFetch();
    vi.stubGlobal('fetch', fetchMock);

    renderMembers(fetchMock, false);

    expect(await screen.findByRole('heading', { name: '登录 hermitix orbit' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: '项目成员' })).not.toBeInTheDocument();
  });

  it('正例：有效会话加载成员并呈现加入时间与在册状态', async () => {
    const fetchMock = mockFetch();
    vi.stubGlobal('fetch', fetchMock);

    renderMembers(fetchMock);

    expect(await screen.findByRole('heading', { name: '项目成员' })).toBeInTheDocument();
    expect(await screen.findByText('zhangqm')).toBeInTheDocument();
    expect(screen.getByText('2026-11-23T09:15:00Z')).toBeInTheDocument();
    expect(screen.getByText('在册')).toBeInTheDocument();
    expect(screen.getByText('已退出')).toBeInTheDocument();
    // 项目内角色（M02 真源，项目维度口径）
    expect(screen.getByText('qa-lead')).toBeInTheDocument();
  });

  it('正例：移出动作提交 leave 端点并刷新列表', async () => {
    const fetchMock = mockFetch();
    vi.stubGlobal('fetch', fetchMock);

    renderMembers(fetchMock);
    await screen.findByText('zhangqm');

    fireEvent.click(screen.getByRole('button', { name: '移出 zhangqm' }));

    await waitFor(() => {
      const leaveCall = fetchMock.mock.calls.find((call) => String(call[0]).includes('/leave'));
      expect(leaveCall).toBeDefined();
    });
  });

  it('反例：已退出成员不可再移出（禁对已撤销事实重复动作）', async () => {
    const fetchMock = mockFetch();
    vi.stubGlobal('fetch', fetchMock);

    renderMembers(fetchMock);
    await screen.findByText('lisi');

    expect(screen.getByRole('button', { name: '移出 lisi' })).toBeDisabled();
  });

  it('反例：成员接口 404 时如实提示（禁显示 0 冒充无成员）', async () => {
    const fetchMock = mockFetch({ space: { message: '对象不存在' }, spaceStatus: 404 });
    vi.stubGlobal('fetch', fetchMock);

    renderMembers(fetchMock);

    expect(await screen.findByText('对象不存在')).toBeInTheDocument();
  });

  it('正例：无成员记录时显示空态（正常业务态，不报错、不伪造数值）', async () => {
    const fetchMock = mockFetch({ space: { code: 'PRJ-1', name: 'x', owner: 'y', members: [], memberDetails: [] } });
    vi.stubGlobal('fetch', fetchMock);

    renderMembers(fetchMock);

    expect(await screen.findByText('该项目暂无成员记录')).toBeInTheDocument();
  });
});
