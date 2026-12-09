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

const PENDING = {
  items: [
    {
      source: 'CHANGE',
      code: 'CR-BL-1',
      kind: '变更请求',
      summary: '口径变更',
      applicant: 'zhangqm',
    },
    {
      source: 'RELEASE',
      code: 'REL-1',
      kind: '发布放行',
      summary: 'v1.0.0 → prod',
      applicant: 'lisi',
    },
  ],
  total: 2,
};

function renderApprovals(fetchMock: ReturnType<typeof vi.fn>): void {
  render(
    <MemoryRouter initialEntries={['/approvals']}>
      <AuthProvider store={createSessionStore(memKv({ 'hermitix.auth.session': 'tok-1' }))}>
        <AppRoutes />
      </AuthProvider>
    </MemoryRouter>,
  );
  void fetchMock;
}

describe('我的审批页（FR-M28：受保护入口与审批动作）', () => {
  it('反例：无有效会话时审批页不可达，直接落登录页', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse({}, 401)));
    render(
      <MemoryRouter initialEntries={['/approvals']}>
        <AuthProvider store={createSessionStore(memKv())}>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>,
    );

    expect(await screen.findByRole('heading', { name: '登录 hermitix orbit' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: '我的审批' })).not.toBeInTheDocument();
  });

  it('正例：有效会话加载待办并按原型字段呈现', async () => {
    const fetchMock = vi.fn().mockImplementation((url: string) => {
      if (String(url).includes('/auth/session')) {
        return Promise.resolve(
          jsonResponse({ username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200),
        );
      }
      if (String(url).includes('/mgmt/approvals')) {
        return Promise.resolve(jsonResponse(PENDING, 200));
      }
      return Promise.resolve(jsonResponse({}, 404));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderApprovals(fetchMock);

    expect(await screen.findByRole('heading', { name: '我的审批' })).toBeInTheDocument();
    expect(await screen.findByText('CR-BL-1')).toBeInTheDocument();
    expect(screen.getByText('REL-1')).toBeInTheDocument();
    expect(screen.getByText('变更请求')).toBeInTheDocument();
    expect(screen.getByText('口径变更')).toBeInTheDocument();
  });

  it('正例：按审批类型筛选（发布放行）只留对应项', async () => {
    const fetchMock = vi.fn().mockImplementation((url: string) => {
      if (String(url).includes('/auth/session')) {
        return Promise.resolve(
          jsonResponse({ username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200),
        );
      }
      return Promise.resolve(jsonResponse(PENDING, 200));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderApprovals(fetchMock);
    await screen.findByText('CR-BL-1');

    fireEvent.mouseDown(screen.getByLabelText('审批类型'));
    fireEvent.click(await screen.findByTitle('发布放行'));

    await waitFor(() => {
      expect(screen.queryByText('CR-BL-1')).not.toBeInTheDocument();
    });
    expect(screen.getByText('REL-1')).toBeInTheDocument();
  });

  it('正例：通过动作提交 source 与 code 并刷新列表', async () => {
    const fetchMock = vi.fn().mockImplementation((url: string, init?: RequestInit) => {
      const target = String(url);
      if (target.includes('/auth/session')) {
        return Promise.resolve(
          jsonResponse({ username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200),
        );
      }
      if (target.includes('/approvals/approve')) {
        return Promise.resolve(
          jsonResponse({ source: 'CHANGE', code: 'CR-BL-1', action: 'APPROVED', auditId: 'AUD-1' }, 200),
        );
      }
      if (target.includes('/mgmt/approvals')) {
        return Promise.resolve(jsonResponse(PENDING, 200));
      }
      void init;
      return Promise.resolve(jsonResponse({}, 404));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderApprovals(fetchMock);
    await screen.findByText('CR-BL-1');

    fireEvent.click(screen.getByRole('button', { name: '通过 CR-BL-1' }));

    await waitFor(() => {
      const approveCall = fetchMock.mock.calls.find((call) =>
        String(call[0]).includes('/approvals/approve'),
      );
      expect(approveCall).toBeDefined();
      expect(approveCall?.[1]).toEqual(
        expect.objectContaining({ body: JSON.stringify({ source: 'CHANGE', code: 'CR-BL-1' }) }),
      );
    });
  });

  it('反例：驳回未填意见时前端拦截（不提交请求）', async () => {
    const fetchMock = vi.fn().mockImplementation((url: string) => {
      if (String(url).includes('/auth/session')) {
        return Promise.resolve(
          jsonResponse({ username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200),
        );
      }
      return Promise.resolve(jsonResponse(PENDING, 200));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderApprovals(fetchMock);
    await screen.findByText('CR-BL-1');

    fireEvent.click(screen.getByRole('button', { name: '驳回 CR-BL-1' }));
    await screen.findByLabelText('驳回意见');
    fireEvent.click(screen.getByRole('button', { name: '确认驳回' }));

    expect(await screen.findByText('驳回必填意见')).toBeInTheDocument();
    expect(
      fetchMock.mock.calls.some((call) => String(call[0]).includes('/approvals/reject')),
    ).toBe(false);
  });

  it('正例：驳回填写意见后提交（带 reason）', async () => {
    const fetchMock = vi.fn().mockImplementation((url: string) => {
      const target = String(url);
      if (target.includes('/auth/session')) {
        return Promise.resolve(
          jsonResponse({ username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200),
        );
      }
      if (target.includes('/approvals/reject')) {
        return Promise.resolve(
          jsonResponse({ source: 'CHANGE', code: 'CR-BL-1', action: 'REJECTED', auditId: 'AUD-2' }, 200),
        );
      }
      return Promise.resolve(jsonResponse(PENDING, 200));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderApprovals(fetchMock);
    await screen.findByText('CR-BL-1');

    fireEvent.click(screen.getByRole('button', { name: '驳回 CR-BL-1' }));
    fireEvent.change(await screen.findByLabelText('驳回意见'), {
      target: { value: '口径待补' },
    });
    fireEvent.click(screen.getByRole('button', { name: '确认驳回' }));

    await waitFor(() => {
      const rejectCall = fetchMock.mock.calls.find((call) =>
        String(call[0]).includes('/approvals/reject'),
      );
      expect(rejectCall).toBeDefined();
      expect(rejectCall?.[1]).toEqual(
        expect.objectContaining({
          body: JSON.stringify({ source: 'CHANGE', code: 'CR-BL-1', reason: '口径待补' }),
        }),
      );
    });
  });

  it('正例：无待办时显示空态（正常业务态，不报错、不伪造数值）', async () => {
    const fetchMock = vi.fn().mockImplementation((url: string) => {
      if (String(url).includes('/auth/session')) {
        return Promise.resolve(
          jsonResponse({ username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200),
        );
      }
      return Promise.resolve(jsonResponse({ items: [], total: 0 }, 200));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderApprovals(fetchMock);

    expect(await screen.findByText('暂无待审批事项')).toBeInTheDocument();
  });

  it('反例：待办加载失败时如实提示（禁显示 0 冒充无待办）', async () => {
    const fetchMock = vi.fn().mockImplementation((url: string) => {
      if (String(url).includes('/auth/session')) {
        return Promise.resolve(
          jsonResponse({ username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200),
        );
      }
      return Promise.resolve(jsonResponse({ message: '会话无效或已过期' }, 401));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderApprovals(fetchMock);

    expect(await screen.findByText('会话无效或已过期')).toBeInTheDocument();
  });
});
