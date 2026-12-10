/**
 * TraceCommentsPage.tsx —— 「追溯评论」页（FR-M20 追溯 / G78 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（trace:read 权限判定在后端）：前端不本地补偿。
 *   - 空列表＝正常业务态（200 空数组，禁误报「数据未初始化」）。
 *   - 新增与解决需 trace:write——本页只读，不触发写操作。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { traceCommentList, type TraceCommentRow } from '../tracecomments/tracecomments.api';

export default function TraceCommentsPage(): React.JSX.Element {
  const { token } = useAuth();
  const [rows, setRows] = useState<readonly TraceCommentRow[]>([]);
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
        const list = await traceCommentList(token);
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
    <main className="trace-comments-page">
      <h1>追溯评论</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : (
        <section className="trace-comment-list" aria-label="评论明细">
          {loading ? (
            <p className="loading">加载中…</p>
          ) : rows.length === 0 ? (
            <p className="empty">暂无评论</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>编号</th>
                  <th>评论对象</th>
                  <th>作者</th>
                  <th>内容</th>
                  <th>状态</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.id}>
                    <td>{row.id}</td>
                    <td>{row.targetCode}</td>
                    <td>{row.author}</td>
                    <td>{row.content}</td>
                    <td>{row.resolved ? '已解决' : '未解决'}</td>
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
