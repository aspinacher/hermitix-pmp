import { describe, expect, it, vi } from 'vitest';
import { ACCESS_ENDPOINTS, myPermissions } from './access.api';
import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

function jsonResponse(body: unknown, status: number): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

const VIEW = {
  items: [
    { permission: 'case:read', module: 'case', action: 'read', scope: '项目', viaRole: 'qa-lead' },
  ],
  consistentWithCatalog: true,
};

describe('我的权限接口客户端（FR-M02：自证视图与项目视图口径）', () => {
  it('正例：拉取自证视图走相对路径并带 Bearer 令牌（默认全量视图）', async () => {
    const fetchMock = vi.fn().mockImplementation(() => Promise.resolve(jsonResponse(VIEW, 200)));
    vi.stubGlobal('fetch', fetchMock);

    const view = await myPermissions('tok-1');

    expect(view.items).toHaveLength(1);
    expect(view.consistentWithCatalog).toBe(true);
    expect(fetchMock).toHaveBeenCalledWith(
      ACCESS_ENDPOINTS.myPermissions,
      expect.objectContaining({
        method: 'GET',
        headers: expect.objectContaining({ Authorization: 'Bearer tok-1' }),
      }),
    );
    expect(String(fetchMock.mock.calls[0][0])).not.toMatch(/^https?:/);
  });

  it('正例：指定项目时携带 project 查询参数（项目视图）', async () => {
    const fetchMock = vi.fn().mockImplementation(() => Promise.resolve(jsonResponse(VIEW, 200)));
    vi.stubGlobal('fetch', fetchMock);

    await myPermissions('tok-1', 'PRJ-1');

    expect(String(fetchMock.mock.calls[0][0])).toContain('project=PRJ-1');
  });

  it('正例：响应无 items 字段时返回空数组（禁抛错）', async () => {
    vi.stubGlobal('fetch', vi.fn().mockImplementation(() => Promise.resolve(jsonResponse({}, 200))));

    const view = await myPermissions('tok-1');

    expect(view.items).toEqual([]);
    expect(view.consistentWithCatalog).toBe(false);
  });

  it('反例：无会话 401 透传统一文案', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation(() => Promise.resolve(jsonResponse({ message: '会话无效或已过期' }, 401))),
    );

    const failure = await myPermissions('tok-1').catch((error: unknown) => error);

    expect(failure).toBeInstanceOf(AuthError);
    expect((failure as AuthError).status).toBe(401);
    expect((failure as AuthError).message).toBe('会话无效或已过期');
  });

  it('反例：网络不可达与服务拒绝分开建模', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new Error('offline')));

    const failure = await myPermissions('tok-1').catch((error: unknown) => error);

    expect(failure).toBeInstanceOf(AuthNetworkError);
    expect(failure).not.toBeInstanceOf(AuthError);
  });
});
