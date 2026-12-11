/**
 * ReviewCommentPage.tsx —— 「评审评论」页（FR-M11 / G148 CRUD 批次续）。
 *
 * 口径：
 *   - 登记与标记均为后端写操作（review:write 权限判定在后端）：前端不本地补偿。
 *   - 两个区块：① 登记评论（评审编号/评论标识/作者/内容）② 标记解决（评论标识/解决开关）。
 *   - 403/409 透出领域文案（无权限/对象不存在）。
 *   - 成功态返回 id 与当前解决布尔（后端状态）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import {
  reviewCommentAdd,
  reviewCommentResolve,
  type ReviewCommentResponse,
} from '../reviewcomment/reviewcomment.api';

export default function ReviewCommentPage(): React.JSX.Element {
  const { token } = useAuth();
  // 登记评论表单
  const [reviewCode, setReviewCode] = useState('');
  const [commentId, setCommentId] = useState('');
  const [author, setAuthor] = useState('');
  const [content, setContent] = useState('');
  // 标记解决表单
  const [resolveId, setResolveId] = useState('');
  const [resolved, setResolved] = useState(true);
  const [result, setResult] = useState<ReviewCommentResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function submitAdd(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || reviewCode === '' || commentId === '' || content === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await reviewCommentAdd(token, reviewCode, { id: commentId, author, content });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  async function submitResolve(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || resolveId === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await reviewCommentResolve(token, resolveId, { resolved });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="review-comment-page">
      <h1>评审评论</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="review-comment-add" aria-label="登记评审评论">
        <h2>登记评论</h2>
        <form onSubmit={(e) => void submitAdd(e)}>
          <label>
            评审编号
            <input value={reviewCode} onChange={(e) => setReviewCode(e.target.value)} required />
          </label>
          <label>
            评论标识
            <input value={commentId} onChange={(e) => setCommentId(e.target.value)} required />
          </label>
          <label>
            作者
            <input value={author} onChange={(e) => setAuthor(e.target.value)} required />
          </label>
          <label>
            内容
            <textarea value={content} onChange={(e) => setContent(e.target.value)} rows={4} required />
          </label>
          <button type="submit" disabled={busy}>
            登记评论
          </button>
        </form>
      </section>
      <section className="review-comment-resolve" aria-label="标记评论解决状态">
        <h2>标记解决</h2>
        <form onSubmit={(e) => void submitResolve(e)}>
          <label>
            评论标识
            <input value={resolveId} onChange={(e) => setResolveId(e.target.value)} required />
          </label>
          <label>
            <input
              type="checkbox"
              checked={resolved}
              onChange={(e) => setResolved(e.target.checked)}
            />
            已解决
          </label>
          <button type="submit" disabled={busy}>
            标记状态
          </button>
        </form>
      </section>
      {result !== null ? (
        <div className="submit-result">
          <p>
            评论 <strong>{result.id}</strong> 解决状态：{result.resolved ? '已解决' : '未解决'}
          </p>
        </div>
      ) : null}
    </main>
  );
}
