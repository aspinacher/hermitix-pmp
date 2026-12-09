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

const ROWS = {
  items: [
    {
      code: 'PRJ-1',
      orgCode: 'ORG-1',
      name: '智慧园区一期',
      owner: 'zhangqm',
      status: '已激活',
      memberCount: 3,
    },
  ],
  total: 1,
};

/** 每次调用返回新 Response（body 是一次性流） */
function mockFetch(overrides?: { space?: unknown; spaceStatus?: number }): ReturnType<typeof vi.fn> {
  return vi.fn().mockImplementation((url: string) => {
    const target = String(url);
    if (target.includes('/auth/session')) {
      return Promise.resolve(
        jsonResponse({ username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200),
      );
    }
    if (target.includes('/orgs/projects/')) {
      return Promise.resolve(
        jsonResponse(
          overrides?.space ?? { code: 'PRJ-1', name: '智慧园区一期', owner: 'zhangqm', members: ['zhangqm', 'lisi'] },
          overrides?.spaceStatus ?? 200,
        ),
      );
    }
    return Promise.resolve(jsonResponse(ROWS, 200));
  });
}

function renderProjects(fetchMock: ReturnType<typeof vi.fn>, withToken = true): void {
  render(
    <MemoryRouter initialEntries={['/projects']}>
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

describe('项目管理页（FR-M01：条目裁剪与项目空间下钻）', () => {
  it('反例：无有效会话时项目管理不可达，直接落登录页', async () => {
    const fetchMock = mockFetch();
    vi.stubGlobal('fetch', fetchMock);

    renderProjects(fetchMock, false);

    expect(await screen.findByRole('heading', { name: '登录 hermitix orbit' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: '项目管理' })).not.toBeInTheDocument();
  });

  it('正例：有效会话加载可见项目并按原型字段呈现', async () => {
    const fetchMock = mockFetch();
    vi.stubGlobal('fetch', fetchMock);

    renderProjects(fetchMock);

    expect(await screen.findByRole('heading', { name: '项目管理' })).toBeInTheDocument();
    expect(await screen.findByText('智慧园区一期')).toBeInTheDocument();
    expect(screen.getByText('PRJ-1')).toBeInTheDocument();
    expect(screen.getByText('ORG-1')).toBeInTheDocument();
    expect(screen.getByText('zhangqm')).toBeInTheDocument();
  });

  it('正例：可见项目计数与条目同源（禁前端另算——后端条目裁剪即计数裁剪）', async () => {
    const fetchMock = mockFetch();
    vi.stubGlobal('fetch', fetchMock);

    renderProjects(fetchMock);
    await screen.findByText('智慧园区一期');

    expect(screen.getByText(/共 1 个可见项目/)).toBeInTheDocument();
  });

  it('正例：下钻项目空间展示成员清单', async () => {
    const fetchMock = mockFetch();
    vi.stubGlobal('fetch', fetchMock);

    renderProjects(fetchMock);
    await screen.findByText('智慧园区一期');

    fireEvent.click(screen.getByRole('button', { name: '查看 PRJ-1' }));

    expect(await screen.findByText('项目空间')).toBeInTheDocument();
    expect(await screen.findByText('zhangqm、lisi')).toBeInTheDocument();
  });

  it('反例：下钻无权限或不存在时如实提示（禁显示 0 冒充成员数）', async () => {
    const fetchMock = mockFetch({ space: { message: '对象不存在' }, spaceStatus: 404 });
    vi.stubGlobal('fetch', fetchMock);

    renderProjects(fetchMock);
    await screen.findByText('智慧园区一期');

    fireEvent.click(screen.getByRole('button', { name: '查看 PRJ-1' }));

    expect(await screen.findByText('对象不存在')).toBeInTheDocument();
  });

  it('正例：无可见项目时显示空态（正常业务态，不报错、不伪造数值）', async () => {
    const fetchMock = vi.fn().mockImplementation((url: string) =>
      Promise.resolve(
        String(url).includes('/auth/session')
          ? jsonResponse({ username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200)
          : jsonResponse({ items: [], total: 0 }, 200),
      ),
    );
    vi.stubGlobal('fetch', fetchMock);

    renderProjects(fetchMock);

    expect(await screen.findByText('暂无可见项目')).toBeInTheDocument();
  });

  it('反例：加载失败时如实提示（禁显示 0 冒充无项目）', async () => {
    const fetchMock = vi.fn().mockImplementation((url: string) =>
      Promise.resolve(
        String(url).includes('/auth/session')
          ? jsonResponse({ username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200)
          : jsonResponse({ message: '会话无效或已过期' }, 401),
      ),
    );
    vi.stubGlobal('fetch', fetchMock);

    renderProjects(fetchMock);

    expect(await screen.findByText('会话无效或已过期')).toBeInTheDocument();
  });
});
