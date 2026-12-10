/**
 * CaseExecutionsPage.tsx —— 「用例执行历史」页（FR-M10 执行记录 / G81 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（case:read 权限判定在后端）：前端不本地补偿。
 *   - 查询表单：输入用例编号→执行历史（编号/版本/判定/执行人）。
 *   - 提交执行记录需 case:write——本页只读，不触发写操作。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { caseExecutionList, type CaseExecutionRow } from '../caseexecutions/caseexecutions.api';

export default function CaseExecutionsPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [rows, setRows] = useState<readonly CaseExecutionRow[] | null>(null);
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
      const data = await caseExecutionList(token, code);
      setRows(data.items);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="case-executions-page">
      <h1>用例执行历史</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="case-execution-query" aria-label="执行历史查询">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            用例编号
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
                  <th>用例版本</th>
                  <th>判定</th>
                  <th>执行人</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.id}>
                    <td>{row.id}</td>
                    <td>v{row.caseVersion}</td>
                    <td>{row.verdict}</td>
                    <td>{row.executor}</td>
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
