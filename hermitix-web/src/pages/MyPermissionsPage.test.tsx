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

const PERMISSIONS = {
  items: [
    { permission: 'case:read', module: 'case', action: 'read', scope: '项目', viaRole: 'qa-lead' },
    { permission: 'case:write', module: 'case', action: 'write', scope: '项目', viaRole: 'qa-lead' },
  ],
  consistentWithCatalog: true,
};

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

/** 每次调用返回新 Response（body 是一次性流） */
function mockFetch(overrides?: { permissions?: unknown; status?: number }): ReturnType<typeof vi.fn> {
  return vi.fn().mockImplementation((url: string) => {
    const target = String(url);
    if (target.includes('/auth/session')) {
      return Promise.resolve(
        jsonResponse({ username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200),
      );
    }
    if (target.includes('/access/my-permissions')) {
      return Promise.resolve(
        jsonResponse(overrides?.permissions ?? PERMISSIONS, overrides?.status ?? 200),
      );
    }
    return Promise.resolve(jsonResponse(PROJECTS, 200));
  });
}

function renderPage(fetchMock: ReturnType<typeof vi.fn>, withToken = true): void {
  render(
    <MemoryRouter initialEntries={['/settings/my-permissions']}>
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

describe('我的权限页（FR-M02：自证视图与项目视图）', () => {
  it('反例：无有效会话时不可达，直接落登录页', async () => {
    const fetchMock = mockFetch();
    vi.stubGlobal('fetch', fetchMock);

    renderPage(fetchMock, false);

    expect(await screen.findByRole('heading', { name: '登录 hermitix orbit' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: '我的权限' })).not.toBeInTheDocument();
  });

  it('正例：有效会话加载自证视图并呈现账号/角色/点数/真源/一致性', async () => {
    const fetchMock = mockFetch();
    vi.stubGlobal('fetch', fetchMock);

    renderPage(fetchMock);

    expect(await screen.findByRole('heading', { name: '我的权限' })).toBeInTheDocument();
    expect(await screen.findByText('case:read')).toBeInTheDocument();
    expect(screen.getByText('zhangqm')).toBeInTheDocument();
    // 摘要区「当前角色」＝viaRole 去重集合（表格列同名，用摘要容器精确定位）
    const summary = document.querySelector('.permissions-summary');
    expect(summary?.textContent).toContain('qa-lead');
    expect(screen.getByText('M02 权限点目录（单一真源）')).toBeInTheDocument();
    expect(screen.getByText('与目录一致')).toBeInTheDocument();
  });

  it('正例：生效权限点数与条目同源（禁前端另算）', async () => {
    const fetchMock = mockFetch();
    vi.stubGlobal('fetch', fetchMock);

    renderPage(fetchMock);
    await screen.findByText('case:read');

    expect(screen.getByText('2')).toBeInTheDocument();
  });

  it('正例：选定项目后请求带 project 参数（项目视图消费后端项目维度）', async () => {
    const fetchMock = mockFetch();
    vi.stubGlobal('fetch', fetchMock);

    renderPage(fetchMock);
    await screen.findByText('case:read');

    fireEvent.mouseDown(screen.getByLabelText('视图范围'));
    fireEvent.click(await screen.findByTitle('智慧园区一期'));

    await waitFor(() => {
      const scoped = fetchMock.mock.calls.filter((call) =>
        String(call[0]).includes('/access/my-permissions?project='),
      );
      expect(scoped.length).toBeGreaterThan(0);
    });
  });

  it('正例：无生效权限时显示空态（正常业务态，不报错、不伪造数值）', async () => {
    const fetchMock = mockFetch({ permissions: { items: [], consistentWithCatalog: true } });
    vi.stubGlobal('fetch', fetchMock);

    renderPage(fetchMock);

    expect(await screen.findByText('暂无生效权限')).toBeInTheDocument();
  });

  it('反例：加载失败时如实提示（禁显示 0 冒充无权限）', async () => {
    const fetchMock = mockFetch({ permissions: { message: '会话无效或已过期' }, status: 401 });
    vi.stubGlobal('fetch', fetchMock);

    renderPage(fetchMock);

    expect(await screen.findByText('会话无效或已过期')).toBeInTheDocument();
  });
});
