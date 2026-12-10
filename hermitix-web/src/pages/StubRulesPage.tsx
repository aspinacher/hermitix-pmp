/**
 * StubRulesPage.tsx —— 「挡板匹配规则」页（FR-M16 挡板联调 / G97 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（stub:read 权限判定在后端）：前端不本地补偿。
 *   - 查询表单：输入挡板编号→匹配规则明细（编号/交易类型/匹配条件/响应模板）。
 *   - 409（挡板不存在）透出领域文案。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { stubRules, type StubRuleRow } from '../stub/stub.api';

export default function StubRulesPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [rows, setRows] = useState<readonly StubRuleRow[] | null>(null);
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
      const data = await stubRules(token, code);
      setRows(data.items);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="stub-rules-page">
      <h1>挡板匹配规则</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="stub-rules-query" aria-label="挡板规则查询">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            挡板编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            查询规则
          </button>
        </form>
        {rows !== null ? (
          rows.length === 0 ? (
            <p className="empty">暂无匹配规则</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>规则编号</th>
                  <th>交易类型</th>
                  <th>匹配条件</th>
                  <th>响应模板</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.id}>
                    <td>{row.id}</td>
                    <td>{row.txType}</td>
                    <td>{row.matchCondition}</td>
                    <td>{row.responseTemplate}</td>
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
