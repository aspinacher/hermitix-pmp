/**
 * CaseReviewDecidePage.tsx —— 「用例评审决定」页（FR-M10 / G143 CRUD 批次续）。
 *
 * 口径：
 *   - 三动作页（提交评审/通过/驳回）——**通过与驳回需 casereview:decide 关键决策
 *     独立授权**（提交需 casereview:write）；403 由后端判定前端不本地补偿。
 *   - 驳回 comment 必填（后端领域守卫拒绝空意见——前端仅做防呆不替代校验）。
 *   - 403/409 透出领域文案（无权限/对象不存在/状态机拒绝）。
 *   - 成功态返回评审状态 label（后端状态机判定）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 *
 * 注：与 G89「用例评审状态」查询页（CaseReviewPage.tsx）分工——本页只触发写操作，
 * 不做状态查询；两页客户端符号隔离（casereview.api vs casereviewdecide.api）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import {
  caseReviewDecidePass,
  caseReviewDecideReject,
  caseReviewDecideSubmit,
  type CaseReviewDecideResponse,
} from '../casereviewdecide/casereviewdecide.api';

export default function CaseReviewDecidePage(): React.JSX.Element {
  const { token } = useAuth();
  const [caseCode, setCaseCode] = useState('');
  const [comment, setComment] = useState('');
  const [result, setResult] = useState<CaseReviewDecideResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit(kind: 'submit' | 'pass' | 'reject'): Promise<void> {
    if (token === null || caseCode === '') {
      return;
    }
    if (kind === 'reject' && comment === '') {
      setError('驳回必须填写意见');
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = kind === 'submit'
        ? await caseReviewDecideSubmit(token, caseCode)
        : kind === 'pass'
          ? await caseReviewDecidePass(token, caseCode)
          : await caseReviewDecideReject(token, caseCode, { comment });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="case-review-decide-page">
      <h1>用例评审决定</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="case-review-decide-form" aria-label="用例评审决定">
        <form onSubmit={(e) => e.preventDefault()}>
          <label>
            用例编号
            <input value={caseCode} onChange={(e) => setCaseCode(e.target.value)} required />
          </label>
          <label>
            驳回意见（驳回必填）
            <textarea
              value={comment}
              onChange={(e) => setComment(e.target.value)}
              rows={3}
            />
          </label>
          <div className="case-review-decide-actions">
            <button type="button" disabled={busy} onClick={() => void submit('submit')}>
              提交评审
            </button>
            <button type="button" disabled={busy} onClick={() => void submit('pass')}>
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
              用例 <strong>{result.case_}</strong> 评审状态：<strong>{result.status}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
