import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import App from './App';

describe('engineering baseline page', () => {
  it('states the delivery boundary explicitly', () => {
    render(<App />);

    expect(screen.getByRole('heading', { name: 'hermitix-pmp' })).toBeInTheDocument();
    expect(screen.getByText(/业务功能尚未交付/)).toBeInTheDocument();
  });

  it('shows a successful backend health result', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(
      new Response(JSON.stringify({ status: 'UP' }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      }),
    ));
    render(<App />);

    fireEvent.click(screen.getByRole('button', { name: '检查后端健康状态' }));

    expect(await screen.findByText('后端健康检查通过')).toBeInTheDocument();
  });

  it('shows backend and network failures without claiming readiness', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new Error('offline')));
    render(<App />);

    fireEvent.click(screen.getByRole('button', { name: '检查后端健康状态' }));

    expect(await screen.findByText('后端健康检查失败')).toBeInTheDocument();
  });

  it('keeps failure guidance env-driven and proxied, without hardcoded ports', async () => {
    // 反硬编码测试锁：门禁正则只认 port/PORT 关键字，管不了中文「端口」话术与
    // 绝对地址话术——由本测试兜底（第六批 App.tsx 文案改口径的守护者）。
    const fetchMock = vi.fn().mockRejectedValue(new Error('offline'));
    vi.stubGlobal('fetch', fetchMock);
    render(<App />);

    fireEvent.click(screen.getByRole('button', { name: '检查后端健康状态' }));

    expect(await screen.findByText('后端健康检查失败')).toBeInTheDocument();
    // 代理目标口径：只能指向 HERMITIX_BACKEND_ORIGIN，不允许写死任何端口数字
    const guidance = screen.getByText(/HERMITIX_BACKEND_ORIGIN/);
    expect(guidance.textContent ?? '').not.toMatch(/\d+/);
    // 健康检查必须走相对路径（dev 代理），不允许绝对地址
    expect(fetchMock).toHaveBeenCalledWith('/actuator/health', expect.anything());
  });
});
