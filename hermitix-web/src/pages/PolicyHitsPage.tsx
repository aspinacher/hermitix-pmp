/**
 * PolicyHitsPage.tsx —— 「策略命中记录」页（FR-M04 访问策略 / G97 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（accesspolicy:read 权限判定在后端）：前端不本地补偿。
 *   - 查询表单：输入策略编号→命中记录明细（编号/用户/IP/效果）。
 *   - 空列表＝正常业务态（200 空数组）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { policyHits, type PolicyHitRow } from '../policyhits/policyhits.api';

export default function PolicyHitsPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [rows, setRows] = useState<readonly PolicyHitRow[] | null>(null);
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
      const data = await policyHits(token, code);
      setRows(data.items);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="policy-hits-page">
      <h1>策略命中记录</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="policy-hits-query" aria-label="策略命中记录查询">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            策略编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            查询命中记录
          </button>
        </form>
        {rows !== null ? (
          rows.length === 0 ? (
            <p className="empty">暂无命中记录</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>命中编号</th>
                  <th>用户</th>
                  <th>IP</th>
                  <th>效果</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.id}>
                    <td>{row.id}</td>
                    <td>{row.user}</td>
                    <td>{row.ip}</td>
                    <td>{row.effect}</td>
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
