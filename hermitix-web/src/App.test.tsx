import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { describe, expect, it, vi } from 'vitest';
import App from './App';
import { createSessionStore, type KeyValueStorage } from './auth/session.store';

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

describe('认证与会话壳（FR-M01：受保护入口 fail-closed）', () => {
  it('反例：无本地令牌时受保护入口不可达，直接落登录页', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse({}, 401)));
    render(<App />);

    expect(await screen.findByRole('heading', { name: '登录 hermitix orbit' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'hermitix-pmp' })).not.toBeInTheDocument();
  });

  it('正例：有效令牌（服务端自检通过）后受保护入口可达并显示当前用户', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        jsonResponse({ username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200),
      ),
    );
    window.sessionStorage.setItem('hermitix.auth.session', 'tok-1');

    render(<App />);

    expect(await screen.findByRole('heading', { name: 'hermitix-pmp' })).toBeInTheDocument();
    expect(await screen.findByText('zhangqm')).toBeInTheDocument();
  });

  it('反例：本地有令牌但服务端判定失效（401）时清令牌并落登录页（禁信任本地存储直接放行）', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(jsonResponse({ message: '会话无效或已过期' }, 401)),
    );
    window.sessionStorage.setItem('hermitix.auth.session', 'tok-stale');

    render(<App />);

    expect(await screen.findByRole('heading', { name: '登录 hermitix orbit' })).toBeInTheDocument();
    await waitFor(() => {
      expect(window.sessionStorage.getItem('hermitix.auth.session')).toBeNull();
    });
  });

  it('正例：登录成功持久化令牌并进入受保护入口', async () => {
    const fetchMock = vi.fn().mockResolvedValue(
      jsonResponse({ token: 'tok-new', username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200),
    );
    vi.stubGlobal('fetch', fetchMock);
    window.sessionStorage.clear();

    render(<App />);

    await screen.findByRole('heading', { name: '登录 hermitix orbit' });
    fireEvent.change(screen.getByLabelText('账号'), { target: { value: 'zhangqm' } });
    fireEvent.change(screen.getByLabelText('口令'), { target: { value: 'Passw0rd-2026' } });
    fireEvent.change(screen.getByLabelText('动态口令（TOTP 6 位）'), { target: { value: '482913' } });
    fireEvent.click(screen.getByRole('button', { name: '登录' }));

    expect(await screen.findByRole('heading', { name: 'hermitix-pmp' })).toBeInTheDocument();
    expect(window.sessionStorage.getItem('hermitix.auth.session')).toBe('tok-new');
  });

  it('反例：登录失败展示服务端统一文案，且不进入受保护入口', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(jsonResponse({ message: '账号或口令或动态口令不正确' }, 401)),
    );
    window.sessionStorage.clear();

    render(<App />);

    await screen.findByRole('heading', { name: '登录 hermitix orbit' });
    fireEvent.change(screen.getByLabelText('账号'), { target: { value: 'zhangqm' } });
    fireEvent.change(screen.getByLabelText('口令'), { target: { value: 'wrong' } });
    fireEvent.change(screen.getByLabelText('动态口令（TOTP 6 位）'), { target: { value: '000000' } });
    fireEvent.click(screen.getByRole('button', { name: '登录' }));

    expect(await screen.findByText('账号或口令或动态口令不正确')).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'hermitix-pmp' })).not.toBeInTheDocument();
    expect(window.sessionStorage.getItem('hermitix.auth.session')).toBeNull();
  });

  it('正例：登出调用服务端撤销并清本地令牌，随后回到登录页', async () => {
    const fetchMock = vi.fn().mockImplementation((url: string) => {
      if (String(url).includes('/auth/session')) {
        return Promise.resolve(
          jsonResponse({ username: 'zhangqm', expiresAt: '2026-12-09T10:00:00Z' }, 200),
        );
      }
      if (String(url).includes('/auth/logout')) {
        return Promise.resolve(new Response(null, { status: 204 }));
      }
      return Promise.resolve(jsonResponse({}, 404));
    });
    vi.stubGlobal('fetch', fetchMock);
    window.sessionStorage.setItem('hermitix.auth.session', 'tok-1');

    render(<App />);

    await screen.findByRole('heading', { name: 'hermitix-pmp' });
    fireEvent.click(screen.getByRole('button', { name: '登出' }));

    expect(await screen.findByRole('heading', { name: '登录 hermitix orbit' })).toBeInTheDocument();
    await waitFor(() => {
      expect(window.sessionStorage.getItem('hermitix.auth.session')).toBeNull();
    });
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/auth/logout',
      expect.objectContaining({ method: 'POST' }),
    );
  });
});
