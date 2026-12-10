/**
 * MilestonesPage.tsx —— 「里程碑查询」页（FR-M06 里程碑 / G76 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（charter:read 权限判定在后端）：前端不本地补偿。
 *   - 查询表单：输入立项单编号→里程碑列表（编号/名称/金额）。
 *   - 409（立项单不存在）透出领域文案；空列表＝正常业务态。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { milestoneList, type MilestoneRow } from '../milestones/milestones.api';

export default function MilestonesPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [rows, setRows] = useState<readonly MilestoneRow[] | null>(null);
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
      const data = await milestoneList(token, code);
      setRows(data.items);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="milestones-page">
      <h1>里程碑查询</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="milestone-query" aria-label="里程碑查询">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            立项单编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            查询里程碑
          </button>
        </form>
        {rows !== null ? (
          rows.length === 0 ? (
            <p className="empty">暂无里程碑</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>编号</th>
                  <th>名称</th>
                  <th>金额</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.code}>
                    <td>{row.code}</td>
                    <td>{row.name}</td>
                    <td>{String(row.amount)}</td>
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
