/**
 * ChaosRunsPage.tsx —— 「混沌演练记录」页（FR-M20 / G95 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（chaos:read 权限判定在后端）：前端不本地补偿。
 *   - 查询表单：输入场景编号→演练记录明细（编号/状态/注入结果）。
 *   - 空列表＝正常业务态（200 空数组）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { chaosRuns, type ChaosRunRow } from '../chaos/chaos.api';

export default function ChaosRunsPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [rows, setRows] = useState<readonly ChaosRunRow[] | null>(null);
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
      const data = await chaosRuns(token, code);
      setRows(data.items);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="chaos-page">
      <h1>混沌演练记录</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="chaos-query" aria-label="演练记录查询">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            场景编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            查询演练记录
          </button>
        </form>
        {rows !== null ? (
          rows.length === 0 ? (
            <p className="empty">暂无演练记录</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>执行编号</th>
                  <th>状态</th>
                  <th>注入结果</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.id}>
                    <td>{row.id}</td>
                    <td>{row.state}</td>
                    <td>{row.injectionResult === '' ? '—' : row.injectionResult}</td>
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
