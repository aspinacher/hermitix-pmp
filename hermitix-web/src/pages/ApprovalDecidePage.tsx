/**
 * ApprovalDecidePage.tsx —— 「审批决定」页（FR-M28 / G137）。
 *
 * 口径：
 *   - 决定为后端写操作（approval:write 权限判定在后端）：前端不本地补偿。
 *   - 表单三字段（来源域下拉/事项码/驳回意见）；**驳回时意见必填**（后端领域守卫）。
 *   - 批准/驳回两个提交动作（互斥）；403/409 透出领域文案（无权限/已决禁再批/空意见）。
 *   - 成功态返回 action 与 auditId（审计留痕标识——后端生成前端只展示）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { approvalApprove, approvalReject, type ApprovalDecideResponse } from '../approvaldecide/approvaldecide.api';

export default function ApprovalDecidePage(): React.JSX.Element {
  const { token } = useAuth();
  const [source, setSource] = useState('RELEASE');
  const [code, setCode] = useState('');
  const [reason, setReason] = useState('');
  const [result, setResult] = useState<ApprovalDecideResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit(kind: 'approve' | 'reject'): Promise<void> {
    if (token === null || code === '') {
      return;
    }
    if (kind === 'reject' && reason === '') {
      setError('驳回必须填写意见');
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const request = { source, code, reason };
      const data = kind === 'approve' ? await approvalApprove(token, request) : await approvalReject(token, request);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="approval-decide-page">
      <h1>审批决定</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="approval-decide-form" aria-label="审批决定">
        <form onSubmit={(e) => e.preventDefault()}>
          <label>
            来源域
            <select value={source} onChange={(e) => setSource(e.target.value)}>
              <option value="RELEASE">RELEASE（发布放行）</option>
              <option value="CHANGE">CHANGE（变更申请）</option>
              <option value="DESIGN_BASELINE">DESIGN_BASELINE（设计基线）</option>
            </select>
          </label>
          <label>
            事项码
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            驳回意见（驳回必填）
            <textarea
              value={reason}
              onChange={(e) => setReason(e.target.value)}
              rows={3}
            />
          </label>
          <div className="approval-decide-actions">
            <button type="button" disabled={busy} onClick={() => void submit('approve')}>
              批准
            </button>
            <button type="button" disabled={busy} onClick={() => void submit('reject')}>
              驳回
            </button>
          </div>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              事项 <strong>{result.code}</strong> 已决定：<strong>{result.action}</strong>（审计 {result.auditId}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
