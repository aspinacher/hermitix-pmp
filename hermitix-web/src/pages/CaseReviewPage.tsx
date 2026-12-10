/**
 * CaseReviewPage.tsx —— 「用例评审状态」页（FR-M10 用例评审 / G89 前端切片）。
 *
 * 口径：
 *   - 状态为后端返回结果（casereview:read 权限判定在后端）：前端不本地补偿。
 *   - 查询表单：输入用例编号→评审状态卡（状态/意见；无记录＝DRAFT 草稿态）。
 *   - 提交/导入需 casereview:write；通过/驳回需 casereview:decide——本页只读，
 *     不触发写操作。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { caseReview, type CaseReviewResponse } from '../casereview/casereview.api';

export default function CaseReviewPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [result, setResult] = useState<CaseReviewResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onQuery(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await caseReview(token, code);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="case-review-page">
      <h1>用例评审状态</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="case-review-query" aria-label="用例评审状态查询">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            用例编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            查询评审状态
          </button>
        </form>
        {result !== null ? (
          <div className="review-result">
            <p className="review-case">
              用例 <strong>{result.case}</strong>
            </p>
            <p className="review-status">
              评审状态：<strong>{result.status}</strong>
            </p>
            <p className="review-comment">
              评审意见：{result.comment === '' ? '—' : result.comment}
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
