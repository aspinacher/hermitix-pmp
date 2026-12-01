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
});
