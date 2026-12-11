/**
 * ReviewDecidePage.tsx —— 「评审决定」页（FR-M11 / G147 CRUD 批次续）。
 *
 * 口径：
 *   - 决定为后端写操作（**review:decide 关键决策独立授权，与 review:write 分离**）：
 *     前端不本地补偿。
 *   - 表单一字段（评审编号）＋双动作（通过/驳回）；403/409 透出领域文案（无权限/
 *     未解决意见拦截/对象不存在——拦截条件由后端领域守卫判定）。
 *   - 成功态返回决定后状态 label（后端状态机判定）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { reviewApprove, reviewReject, type ReviewDecideResponse } from '../reviewdecide/reviewdecide.api';

export default function ReviewDecidePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [result, setResult] = useState<ReviewDecideResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit(kind: 'approve' | 'reject'): Promise<void> {
    if (token === null || code === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = kind === 'approve' ? await reviewApprove(token, code) : await reviewReject(token, code);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="review-decide-page">
      <h1>评审决定</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="review-decide-form" aria-label="评审决定">
        <form onSubmit={(e) => e.preventDefault()}>
          <label>
            评审编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <div className="review-decide-actions">
            <button type="button" disabled={busy} onClick={() => void submit('approve')}>
              评审通过
            </button>
            <button type="button" disabled={busy} onClick={() => void submit('reject')}>
              评审驳回
            </button>
          </div>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              评审 <strong>{result.code}</strong> 当前状态：<strong>{result.status}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
