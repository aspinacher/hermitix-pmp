/**
 * LayoutViewPage.tsx —— 「工作台布局查看」页（FR-M30 / G72 前端切片）。
 *
 * 口径：
 *   - 布局为后端返回结果（layout:read 权限判定在后端）：前端不本地补偿。
 *   - 查询表单：输入断点（desktop/tablet/mobile）→展示布局 JSON（后端真源；
 *     损坏/版本不符后端回落默认——永不报错白屏）。
 *   - 保存与重置需 layout:write——本页只读，不触发写操作。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { loadLayout, type LayoutResponse } from '../layoutview/layout.api';

export default function LayoutViewPage(): React.JSX.Element {
  const { token } = useAuth();
  const [breakpoint, setBreakpoint] = useState('');
  const [result, setResult] = useState<LayoutResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onQuery(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || breakpoint === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await loadLayout(token, breakpoint);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="layout-view-page">
      <h1>工作台布局</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="layout-query" aria-label="布局查询">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            断点
            <input value={breakpoint} onChange={(e) => setBreakpoint(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            查看布局
          </button>
        </form>
        {result !== null ? (
          <div className="layout-result">
            <p className="layout-breakpoint">
              断点：<strong>{result.breakpoint}</strong>
            </p>
            <pre className="layout-json">{result.layout}</pre>
          </div>
        ) : null}
      </section>
    </main>
  );
}
