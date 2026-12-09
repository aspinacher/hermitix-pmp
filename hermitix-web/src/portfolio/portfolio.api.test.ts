import { describe, expect, it, vi } from 'vitest';
import { PORTFOLIO_ENDPOINTS, portfolioOverview } from './portfolio.api';
import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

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
  ],
  total: 1,
};

describe('组合总览接口客户端（FR-M27：契约与计数口径）', () => {
  it('正例：拉取总览走相对路径并带 Bearer 令牌', async () => {
    const fetchMock = vi.fn().mockImplementation(() => Promise.resolve(jsonResponse(OVERVIEW, 200)));
    vi.stubGlobal('fetch', fetchMock);

    const overview = await portfolioOverview('tok-1');

    expect(overview.owner).toBe('zhangqm');
    expect(overview.items).toHaveLength(1);
    expect(overview.total).toBe(1);
    expect(fetchMock).toHaveBeenCalledWith(
      PORTFOLIO_ENDPOINTS.overview,
      expect.objectContaining({
        method: 'GET',
        headers: expect.objectContaining({ Authorization: 'Bearer tok-1' }),
      }),
    );
    expect(String(fetchMock.mock.calls[0][0])).not.toMatch(/^https?:/);
  });

  it('正例：响应无 items 字段时返回空数组（禁抛错）', async () => {
    vi.stubGlobal('fetch', vi.fn().mockImplementation(() => Promise.resolve(jsonResponse({}, 200))));

    const overview = await portfolioOverview('tok-1');

    expect(overview.items).toEqual([]);
    expect(overview.total).toBe(0);
  });

  it('正例：total 缺失时按明细行数兜底（禁 NaN 计数）', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation(() =>
        Promise.resolve(jsonResponse({ owner: 'zhangqm', items: OVERVIEW.items }, 200)),
      ),
    );

    const overview = await portfolioOverview('tok-1');

    expect(overview.total).toBe(1);
  });

  it('反例：无权限下钻 409 统一文案透传（禁泄露存在性）', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation(() => Promise.resolve(jsonResponse({ message: '对象不存在' }, 409))),
    );

    const failure = await portfolioOverview('tok-1').catch((error: unknown) => error);

    expect(failure).toBeInstanceOf(AuthError);
    expect((failure as AuthError).status).toBe(409);
    expect((failure as AuthError).message).toBe('对象不存在');
  });

  it('反例：网络不可达与服务拒绝分开建模', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new Error('offline')));

    const failure = await portfolioOverview('tok-1').catch((error: unknown) => error);

    expect(failure).toBeInstanceOf(AuthNetworkError);
    expect(failure).not.toBeInstanceOf(AuthError);
  });
});
