/**
 * CaseVersionsPage.tsx —— 「用例版本历史」页（FR-M10 版本历史 / G80 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（case:read 权限判定在后端）：前端不本地补偿。
 *   - 查询表单：输入用例编号→版本历史（版本/备注/作者/步骤数）。
 *   - 新建版本与恢复需 case:write——本页只读，不触发写操作。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { caseVersionList, type CaseVersionRow } from '../caseversions/caseversions.api';

export default function CaseVersionsPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [rows, setRows] = useState<readonly CaseVersionRow[] | null>(null);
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
      const data = await caseVersionList(token, code);
      setRows(data.items);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="case-versions-page">
      <h1>用例版本历史</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="case-version-query" aria-label="版本历史查询">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            用例编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            查询版本
          </button>
        </form>
        {rows !== null ? (
          rows.length === 0 ? (
            <p className="empty">暂无版本</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>版本</th>
                  <th>备注</th>
                  <th>作者</th>
                  <th>步骤数</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.version}>
                    <td>v{row.version}</td>
                    <td>{row.note}</td>
                    <td>{row.author}</td>
                    <td>{String(row.steps)}</td>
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
