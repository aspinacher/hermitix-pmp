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

const OVERVIEW = {
  owner: 'zhangqm',
  items: [
    {
      projectCode: 'p1',
      stage: '需求基线',
      pendingApprovals: 2,
      openRisks: 1,
      lastReleaseState: 'RELEASED',
    },
    {
      projectCode: 'p2',
      stage: '发布验收',
      pendingApprovals: 3,
      openRisks: 4,
      lastReleaseState: 'NONE',
    },
  ],
  total: 2,
};

/** 每次调用返回新 Response（body 是一次性流，复用同一对象第二次读会抛「Body is unusable」） */
function mockFetch(overview: unknown, status = 200): ReturnType<typeof vi.fn> {
  return vi.fn().mockImplementation((url: string) =>
    Promise.resolve(
      String(url).includes('/auth/session')
        ? jsonResponse({ username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200)
        : jsonResponse(overview, status),
    ),
  );
}

function renderPortfolio(fetchMock: ReturnType<typeof vi.fn>, withToken = true): void {
  render(
    <MemoryRouter initialEntries={['/portfolio']}>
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

describe('项目组合总览页（FR-M27：受保护入口与计数同源）', () => {
  it('反例：无有效会话时组合总览不可达，直接落登录页', async () => {
    const fetchMock = mockFetch(OVERVIEW);
    vi.stubGlobal('fetch', fetchMock);

    renderPortfolio(fetchMock, false);

    expect(await screen.findByRole('heading', { name: '登录 hermitix orbit' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: '项目组合总览' })).not.toBeInTheDocument();
  });

  it('正例：有效会话加载总览并按原型字段呈现', async () => {
    const fetchMock = mockFetch(OVERVIEW);
    vi.stubGlobal('fetch', fetchMock);

    renderPortfolio(fetchMock);

    expect(await screen.findByRole('heading', { name: '项目组合总览' })).toBeInTheDocument();
    expect(await screen.findByText('p1')).toBeInTheDocument();
    expect(screen.getByText('p2')).toBeInTheDocument();
    expect(screen.getByText('需求基线')).toBeInTheDocument();
    expect(screen.getByText('RELEASED')).toBeInTheDocument();
  });

  it('正例：统计卡与逐项目明细同源（待审批合计＝各行之和，开放风险合计＝各行之和）', async () => {
    const fetchMock = mockFetch(OVERVIEW);
    vi.stubGlobal('fetch', fetchMock);

    renderPortfolio(fetchMock);
    await screen.findByText('p1');

    const stats = document.querySelector('.portfolio-stats');
    expect(stats?.textContent).toContain('可见项目');
    expect(stats?.textContent).toContain('2'); // 可见项目＝2 行
    expect(stats?.textContent).toContain('5'); // 待审批＝2+3
    expect(stats?.textContent).toContain('5'); // 开放风险＝1+4
  });

  it('正例：按阶段筛选只留对应行（统计卡保持组合口径不随筛选变化）', async () => {
    const fetchMock = mockFetch(OVERVIEW);
    vi.stubGlobal('fetch', fetchMock);

    renderPortfolio(fetchMock);
    await screen.findByText('p1');

    fireEvent.mouseDown(screen.getByLabelText('阶段'));
    fireEvent.click(await screen.findByTitle('发布验收'));

    await waitFor(() => {
      expect(screen.queryByText('p1')).not.toBeInTheDocument();
    });
    expect(screen.getByText('p2')).toBeInTheDocument();
    const stats = document.querySelector('.portfolio-stats');
    expect(stats?.textContent).toContain('2'); // 可见项目仍为组合口径 2
  });

  it('正例：无可见项目时显示空态（正常业务态，不报错、不伪造数值）', async () => {
    const fetchMock = mockFetch({ owner: 'zhangqm', items: [], total: 0 });
    vi.stubGlobal('fetch', fetchMock);

    renderPortfolio(fetchMock);

    expect(await screen.findByText('暂无可显示的项目')).toBeInTheDocument();
  });

  it('反例：加载失败时如实提示（禁显示 0 冒充无项目）', async () => {
    const fetchMock = mockFetch({ message: '会话无效或已过期' }, 401);
    vi.stubGlobal('fetch', fetchMock);

    renderPortfolio(fetchMock);

    expect(await screen.findByText('会话无效或已过期')).toBeInTheDocument();
  });
});
