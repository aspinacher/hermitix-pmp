/**
 * OpsEventsPage.tsx —— 「值班事件」页（FR-M17 / G60 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（ops:read 权限判定在后端）：前端不本地补偿。
 *   - 空态（409 数据未初始化）与错误态 fail-closed 显式呈现（禁留白屏）。
 *   - 状态着色按后端 label（事件等级/状态语义由后端真源）。
 */

import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { incidentList, type IncidentRow } from '../ops/ops.api';

export default function OpsEventsPage(): React.JSX.Element {
  const { token } = useAuth();
  const [rows, setRows] = useState<readonly IncidentRow[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    async function load(): Promise<void> {
      if (token === null) {
        return;
      }
      setLoading(true);
      setError(null);
      try {
        const list = await incidentList(token);
        if (cancelled) {
          return;
        }
        setRows(list.items);
      } catch (err) {
        if (cancelled) {
          return;
        }
        setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
      } finally {
        if (!cancelled) {
          setLoading(false);
        }
      }
    }
    void load();
    return () => {
      cancelled = true;
    };
  }, [token]);

  return (
    <main className="ops-events-page">
      <h1>值班事件列表</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : (
        <section className="incident-list" aria-label="值班事件明细">
          {loading ? (
            <p className="loading">加载中…</p>
          ) : rows.length === 0 ? (
            <p className="empty">暂无值班事件</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>编号</th>
                  <th>摘要</th>
                  <th>等级</th>
                  <th>状态</th>
                  <th>指派给</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.code}>
                    <td>{row.code}</td>
                    <td>{row.summary}</td>
                    <td>{row.level}</td>
                    <td>{row.state}</td>
                    <td>{row.assignee === '' ? '未指派' : row.assignee}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </section>
      )}
    </main>
  );
}
