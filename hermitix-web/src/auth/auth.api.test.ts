import { describe, expect, it, vi } from 'vitest';
import { AUTH_ENDPOINTS, login, logout, session } from './auth.api';
import { AuthError, AuthNetworkError } from './auth.contracts';

function jsonResponse(body: unknown, status: number): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

describe('认证接口客户端（FR-M01：契约与错误口径）', () => {
  it('正例：登录成功返回令牌与用户（相对路径，禁硬编码地址）', async () => {
    const fetchMock = vi.fn().mockResolvedValue(
      jsonResponse({ token: 'tok-1', username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200),
    );
    vi.stubGlobal('fetch', fetchMock);

    const result = await login({ username: 'zhangqm', password: 'Passw0rd-2026', totp: '482913' });

    expect(result.token).toBe('tok-1');
    expect(result.username).toBe('zhangqm');
    expect(fetchMock).toHaveBeenCalledWith(
      AUTH_ENDPOINTS.login,
      expect.objectContaining({ method: 'POST' }),
    );
    expect(String(fetchMock.mock.calls[0][0])).not.toMatch(/^https?:/);
  });

  it('反例：401 统一文案透传（禁前端自行区分账号/口令/动态口令错误）', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(jsonResponse({ message: '账号或口令或动态口令不正确' }, 401)),
    );

    const failure = await login({
      username: 'zhangqm',
      password: 'wrong',
      totp: '000000',
    }).catch((error: unknown) => error);

    expect(failure).toBeInstanceOf(AuthError);
    expect((failure as AuthError).status).toBe(401);
    expect((failure as AuthError).message).toBe('账号或口令或动态口令不正确');
  });

  it('反例：网络不可达与服务拒绝分开建模（禁把服务故障当凭据错误）', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new Error('offline')));

    const failure = await session('tok-1').catch((error: unknown) => error);

    expect(failure).toBeInstanceOf(AuthNetworkError);
    expect(failure).not.toBeInstanceOf(AuthError);
  });

  it('正例：会话自检带 Bearer 令牌（相对路径）', async () => {
    const fetchMock = vi.fn().mockResolvedValue(
      jsonResponse({ username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200),
    );
    vi.stubGlobal('fetch', fetchMock);

    const info = await session('tok-1');

    expect(info.username).toBe('zhangqm');
    expect(fetchMock).toHaveBeenCalledWith(
      AUTH_ENDPOINTS.session,
      expect.objectContaining({
        method: 'GET',
        headers: expect.objectContaining({ Authorization: 'Bearer tok-1' }),
      }),
    );
  });

  it('正例：登出调用服务端撤销（204，无响应体）', async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response(null, { status: 204 }));
    vi.stubGlobal('fetch', fetchMock);

    await logout('tok-1');

    expect(fetchMock).toHaveBeenCalledWith(
      AUTH_ENDPOINTS.logout,
      expect.objectContaining({
        method: 'POST',
        headers: expect.objectContaining({ Authorization: 'Bearer tok-1' }),
      }),
    );
  });

  it('反例：响应体损坏时用统一兜底文案（禁把解析失败伪装成业务消息）', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(new Response('not-json', { status: 500 })),
    );

    const failure = await session('tok-1').catch((error: unknown) => error);

    expect(failure).toBeInstanceOf(AuthError);
    expect((failure as AuthError).message).toBe('请求失败，请稍后重试');
  });
});
