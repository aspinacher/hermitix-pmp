/**
 * ReleaseOrdersPage.tsx —— 「发布单列表」页（FR-M07 / G52 前端切片）。
 *
 * 口径：
 *   - 列表为后端条目裁剪结果（FR-M27）：前端不做二次过滤、不做计数补偿。
 *   - 空态（409 数据未初始化）与错误态 fail-closed 显式呈现（禁留白屏）。
 *   - 状态着色按后端 label（待放行/已放行/已验收语义由后端真源）。
 */

import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { releaseOrders, type ReleaseOrderRow } from '../releases/releases.api';

export default function ReleaseOrdersPage(): React.JSX.Element {
  const { token } = useAuth();
  const [rows, setRows] = useState<readonly ReleaseOrderRow[]>([]);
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
        const list = await releaseOrders(token);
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
    <main className="releases-page">
      <h1>发布单列表</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : (
        <section className="release-list" aria-label="发布单明细">
          {loading ? (
            <p className="loading">加载中…</p>
          ) : rows.length === 0 ? (
            <p className="empty">暂无可见发布单</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>编号</th>
                  <th>版本</th>
                  <th>环境</th>
                  <th>状态</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.code}>
                    <td>{row.code}</td>
                    <td>{row.version}</td>
                    <td>{row.environment}</td>
                    <td>{row.status}</td>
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
