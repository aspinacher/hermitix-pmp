import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { describe, expect, it, vi } from 'vitest';
import { AuthProvider } from '../auth/AuthProvider';
import { createSessionStore, type KeyValueStorage } from '../auth/session.store';
import WorkspacePage from '../pages/WorkspacePage';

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

function renderPage(fetchMock: ReturnType<typeof vi.fn>): void {
  render(
    <MemoryRouter>
      <AuthProvider store={createSessionStore(memKv({ 'hermitix.auth.session': 'tok-1' }))}>
        <WorkspacePage />
      </AuthProvider>
    </MemoryRouter>,
  );
  void fetchMock;
}

/** 会话自检成功、待办接口按 pending 定制（每次调用返回新 Response——body 是一次性流） */
function mockFetch(pending: unknown, pendingStatus = 200): ReturnType<typeof vi.fn> {
  return vi.fn().mockImplementation((url: string) =>
    Promise.resolve(
      String(url).includes('/auth/session')
        ? jsonResponse({ username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200)
        : jsonResponse(pending, pendingStatus),
    ),
  );
}

describe('工作台面板真实内容（FR-M28：待办计数接真源）', () => {
  it('正例：待办面板显示真实计数（与审批中心同源，禁占位文案冒充）', async () => {
    const fetchMock = mockFetch({
      items: [
        { source: 'CHANGE', code: 'CR-1', kind: '变更请求', summary: 'x', applicant: 'a' },
        { source: 'RELEASE', code: 'REL-1', kind: '发布放行', summary: 'y', applicant: 'b' },
      ],
      total: 2,
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage(fetchMock);

    await waitFor(() => {
      expect(screen.getByTestId('ws-my-todo-count').textContent).toBe('2');
    });
    expect(screen.queryByText(/随 MGMT-09/)).not.toBeInTheDocument();
  });

  it('正例：无待办时显示真实 0（不是占位说明，也不是故障伪装）', async () => {
    const fetchMock = mockFetch({ items: [], total: 0 });
    vi.stubGlobal('fetch', fetchMock);

    renderPage(fetchMock);

    await waitFor(() => {
      expect(screen.getByTestId('ws-my-todo-count').textContent).toBe('0');
    });
  });

  it('反例：取数失败时如实标记不可用（禁显示 0 冒充「无待办」）', async () => {
    const fetchMock = mockFetch({ message: '审批接口拒绝' }, 401);
    vi.stubGlobal('fetch', fetchMock);

    renderPage(fetchMock);

    expect(await screen.findByText(/待办计数暂不可用/)).toBeInTheDocument();
    expect(screen.queryByTestId('ws-my-todo-count')).not.toBeInTheDocument();
  });
});
