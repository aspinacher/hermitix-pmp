import { describe, expect, it, vi } from 'vitest';
import { ORG_ENDPOINTS, projectSpace, visibleProjects } from './orgs.api';
import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

function jsonResponse(body: unknown, status: number): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

const ROW = {
  code: 'PRJ-1',
  orgCode: 'ORG-1',
  name: '智慧园区一期',
  owner: 'zhangqm',
  status: '已激活',
  memberCount: 3,
};

describe('项目/组织接口客户端（FR-M01：契约与条目裁剪口径）', () => {
  it('正例：拉取可见项目走相对路径并带 Bearer 令牌', async () => {
    const fetchMock = vi.fn().mockImplementation(() =>
      Promise.resolve(jsonResponse({ items: [ROW], total: 1 }, 200)),
    );
    vi.stubGlobal('fetch', fetchMock);

    const rows = await visibleProjects('tok-1');

    expect(rows).toHaveLength(1);
    expect(rows[0].code).toBe('PRJ-1');
    expect(rows[0].memberCount).toBe(3);
    expect(fetchMock).toHaveBeenCalledWith(
      ORG_ENDPOINTS.projects,
      expect.objectContaining({
        method: 'GET',
        headers: expect.objectContaining({ Authorization: 'Bearer tok-1' }),
      }),
    );
    expect(String(fetchMock.mock.calls[0][0])).not.toMatch(/^https?:/);
  });

  it('正例：按组织筛选时携带 org 查询参数', async () => {
    const fetchMock = vi.fn().mockImplementation(() =>
      Promise.resolve(jsonResponse({ items: [], total: 0 }, 200)),
    );
    vi.stubGlobal('fetch', fetchMock);

    await visibleProjects('tok-1', 'ORG-1');

    expect(String(fetchMock.mock.calls[0][0])).toContain('org=ORG-1');
  });

  it('正例：响应无 items 字段时返回空数组（禁抛错）', async () => {
    vi.stubGlobal('fetch', vi.fn().mockImplementation(() => Promise.resolve(jsonResponse({}, 200))));

    expect(await visibleProjects('tok-1')).toEqual([]);
  });

  it('正例：项目空间视图含成员清单', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation(() =>
        Promise.resolve(
          jsonResponse(
            { code: 'PRJ-1', name: '智慧园区一期', owner: 'zhangqm', members: ['zhangqm', 'lisi'] },
            200,
          ),
        ),
      ),
    );

    const space = await projectSpace('tok-1', 'PRJ-1');

    expect(space.members).toEqual(['zhangqm', 'lisi']);
  });

  it('反例：非成员与不存在统一 404 透传（禁泄露存在性）', async () => {
    vi.stubGlobal('fetch', vi.fn().mockImplementation(() => Promise.resolve(jsonResponse({ message: '对象不存在' }, 404))));

    const failure = await projectSpace('tok-1', 'PRJ-X').catch((error: unknown) => error);

    expect(failure).toBeInstanceOf(AuthError);
    expect((failure as AuthError).status).toBe(404);
    expect((failure as AuthError).message).toBe('对象不存在');
  });

  it('反例：网络不可达与服务拒绝分开建模', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new Error('offline')));

    const failure = await visibleProjects('tok-1').catch((error: unknown) => error);

    expect(failure).toBeInstanceOf(AuthNetworkError);
    expect(failure).not.toBeInstanceOf(AuthError);
  });
});
