/**
 * StakeholdersPage.tsx —— 「干系人查询」页（FR-M06 干系人 / G85 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（charter:read 权限判定在后端）：前端不本地补偿。
 *   - 查询表单：输入立项单编号→干系人列表（编号/名称/角色/影响力/通知开关）。
 *   - 新增需 charter:write——本页只读，不触发写操作。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { stakeholderList, type StakeholderRow } from '../stakeholders/stakeholders.api';

export default function StakeholdersPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [rows, setRows] = useState<readonly StakeholderRow[] | null>(null);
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
      const data = await stakeholderList(token, code);
      setRows(data.items);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="stakeholders-page">
      <h1>干系人查询</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="stakeholder-query" aria-label="干系人查询">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            立项单编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            查询干系人
          </button>
        </form>
        {rows !== null ? (
          rows.length === 0 ? (
            <p className="empty">暂无干系人</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>编号</th>
                  <th>名称</th>
                  <th>角色</th>
                  <th>影响力</th>
                  <th>通知</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.id}>
                    <td>{row.id}</td>
                    <td>{row.name}</td>
                    <td>{row.role}</td>
                    <td>{row.influence}</td>
                    <td>{row.notifyEnabled ? '开' : '关'}</td>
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
