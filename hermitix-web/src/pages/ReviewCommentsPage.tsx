/**
 * ReviewCommentsPage.tsx —— 「评审评论」页（FR-M06 评审 / G79 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（review:read 权限判定在后端）：前端不本地补偿。
 *   - 查询表单：输入评审单编号→评论列表（编号/作者/内容/状态）。
 *   - 新增与解决需 review:write——本页只读，不触发写操作。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { reviewCommentList, type ReviewCommentRow } from '../reviewcomments/reviewcomments.api';

export default function ReviewCommentsPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [rows, setRows] = useState<readonly ReviewCommentRow[] | null>(null);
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
      const data = await reviewCommentList(token, code);
      setRows(data.items);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="review-comments-page">
      <h1>评审评论</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="review-comment-query" aria-label="评审评论查询">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            评审单编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            查询评论
          </button>
        </form>
        {rows !== null ? (
          rows.length === 0 ? (
            <p className="empty">暂无评论</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>编号</th>
                  <th>作者</th>
                  <th>内容</th>
                  <th>状态</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.id}>
                    <td>{row.id}</td>
                    <td>{row.author}</td>
                    <td>{row.content}</td>
                    <td>{row.resolved ? '已解决' : '未解决'}</td>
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
