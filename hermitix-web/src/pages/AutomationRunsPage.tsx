/**
 * AutomationRunsPage.tsx —— 「自动化执行记录」页（FR-M21 / G97 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（automation:read 权限判定在后端）：前端不本地补偿。
 *   - 查询表单：输入规格编号→执行记录明细（编号/版本/触发/判定/重试次数）。
 *   - 空列表＝正常业务态（200 空数组）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { automationRuns, type AutomationRunRow } from '../automationruns/automationruns.api';

export default function AutomationRunsPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [rows, setRows] = useState<readonly AutomationRunRow[] | null>(null);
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
      const data = await automationRuns(token, code);
      setRows(data.items);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="automation-runs-page">
      <h1>自动化执行记录</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="automation-runs-query" aria-label="自动化执行记录查询">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            规格编号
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
                  <th>规格版本</th>
                  <th>触发方式</th>
                  <th>判定</th>
                  <th>重试</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.id}>
                    <td>{row.id}</td>
                    <td>v{row.specVersion}</td>
                    <td>{row.trigger}</td>
                    <td>{row.verdict === '' ? '—' : row.verdict}</td>
                    <td>{String(row.attempt)}</td>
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
