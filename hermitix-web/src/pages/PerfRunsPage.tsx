/**
 * PerfRunsPage.tsx —— 「性能执行记录」页（FR-M15 性能演练 / G88 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（performance:read 权限判定在后端）：前端不本地补偿。
 *   - **投影限制（后端现状）**：行内仅 id/trigger 两字段（极简投影——其余字段
 *     待后端扩展，诚实登记）。
 *   - 发起执行/监控/报告需 performance:write——本页只读，不触发写操作。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { perfRuns, type PerfRunRow } from '../performance/performance.api';

export default function PerfRunsPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [rows, setRows] = useState<readonly PerfRunRow[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onQuery(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setRows(null);
    try {
      const data = await perfRuns(token, code);
      setRows(data.items);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="perf-runs-page">
      <h1>性能执行记录</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="perf-runs-query" aria-label="性能执行记录查询">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            场景编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            查询执行记录
          </button>
        </form>
        {rows !== null ? (
          rows.length === 0 ? (
            <p className="empty">暂无执行记录</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>执行编号</th>
                  <th>触发方式</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.id}>
                    <td>{row.id}</td>
                    <td>{row.trigger}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )
        ) : null}
      </section>
    </main>
  );
}
