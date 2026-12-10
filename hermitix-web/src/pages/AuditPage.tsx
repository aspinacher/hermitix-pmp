/**
 * AuditPage.tsx —— 「审计日志」页（FR-M03 / G53 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（audit:read 权限判定在后端）：前端不本地补偿。
 *   - 空列表＝正常业务态（200 空数组），禁误报「数据未初始化」。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { auditList, type AuditRow } from '../audit/audit.api';

export default function AuditPage(): React.JSX.Element {
  const { token } = useAuth();
  const [rows, setRows] = useState<readonly AuditRow[]>([]);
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
        const list = await auditList(token);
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
    <main className="audit-page">
      <h1>审计日志</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : (
        <section className="audit-list" aria-label="审计明细">
          {loading ? (
            <p className="loading">加载中…</p>
          ) : rows.length === 0 ? (
            <p className="empty">暂无审计记录</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>编号</th>
                  <th>操作者</th>
                  <th>对象类型</th>
                  <th>对象编号</th>
                  <th>变更前</th>
                  <th>变更后</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.id}>
                    <td>{row.id}</td>
                    <td>{row.operator}</td>
                    <td>{row.objectType}</td>
                    <td>{row.objectCode}</td>
                    <td>{row.before ?? '—'}</td>
                    <td>{row.after ?? '—'}</td>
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
