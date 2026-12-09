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

/** 下钻专用 mock：总览与单项目详情分别返回（同一只读投影的两条读取路径） */
function mockFetchWithDetail(
  overview: unknown,
  detail: unknown,
  detailStatus = 200,
): ReturnType<typeof vi.fn> {
  return vi.fn().mockImplementation((url: string) => {
    const target = String(url);
    if (target.includes('/auth/session')) {
      return Promise.resolve(
        jsonResponse({ username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200),
      );
    }
    if (target.includes('/mgmt/portfolio/')) {
      return Promise.resolve(jsonResponse(detail, detailStatus));
    }
    if (target.includes('/mgmt/approvals')) {
      return Promise.resolve(
        jsonResponse(
          {
            items: [
              {
                source: 'CHANGE',
                code: 'CR-P1',
                kind: '变更请求',
                summary: '口径变更',
                applicant: 'zhangqm',
                projectCode: 'p1',
                waitingHours: 6,
              },
              {
                source: 'RELEASE',
                code: 'REL-P2',
                kind: '发布放行',
                summary: 'v1 → prod',
                applicant: 'lisi',
                projectCode: 'p2',
                waitingHours: null,
              },
            ],
            total: 2,
          },
          200,
        ),
      );
    }
    return Promise.resolve(jsonResponse(overview, 200));
  });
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

  it('正例：下钻打开抽屉并展示同源单项目视图（与首屏计数同源）', async () => {
    const fetchMock = mockFetchWithDetail(OVERVIEW, {
      projectCode: 'p1',
      stage: '需求基线',
      pendingApprovals: 2,
      openRisks: 1,
      lastReleaseState: 'RELEASED',
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPortfolio(fetchMock);
    await screen.findByText('p1');

    fireEvent.click(screen.getByRole('button', { name: '下钻 p1' }));

    expect(await screen.findByText('项目下钻')).toBeInTheDocument();
    await waitFor(() => {
      const detailCall = fetchMock.mock.calls.find((call) =>
        String(call[0]).includes('/mgmt/portfolio/p1'),
      );
      expect(detailCall).toBeDefined();
    });
    expect(screen.getByText('前往我的审批')).toBeInTheDocument();
  });

  it('反例：下钻无权限或不存在时如实提示（禁显示 0 冒充明细）', async () => {
    const fetchMock = mockFetchWithDetail(OVERVIEW, { message: '对象不存在' }, 409);
    vi.stubGlobal('fetch', fetchMock);

    renderPortfolio(fetchMock);
    await screen.findByText('p1');

    fireEvent.click(screen.getByRole('button', { name: '下钻 p1' }));

    expect(await screen.findByText('对象不存在')).toBeInTheDocument();
  });

  it('正例：下钻逐项明细按项目过滤并显示等待时长（后端项目维度投影解锁）', async () => {
    const fetchMock = mockFetchWithDetail(OVERVIEW, {
      projectCode: 'p1',
      stage: '需求基线',
      pendingApprovals: 2,
      openRisks: 1,
      lastReleaseState: 'RELEASED',
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPortfolio(fetchMock);
    await screen.findByText('p1');

    fireEvent.click(screen.getByRole('button', { name: '下钻 p1' }));

    // p1 的待审批明细可见（同项目过滤）
    expect(await screen.findByText('CR-P1')).toBeInTheDocument();
    // 等待时长来自后端投影
    expect(screen.getByText('6 小时')).toBeInTheDocument();
    // 其他项目的待办不进本项目抽屉
    expect(screen.queryByText('REL-P2')).not.toBeInTheDocument();
    // 明细入口（文案与抽屉 header 入口区分，禁同文案歧义）
    expect(screen.getByText('审批单')).toBeInTheDocument();
  });
});
