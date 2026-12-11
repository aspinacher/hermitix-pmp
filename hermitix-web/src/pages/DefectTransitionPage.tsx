/**
 * DefectTransitionPage.tsx —— 「缺陷状态迁移」页（FR-M13 / G150 CRUD 批次续）。
 *
 * 口径：
 *   - 迁移为后端写操作（defect:write 权限判定在后端）：前端不本地补偿。
 *   - 表单两字段（缺陷码/目标状态下拉）；403/409 透出领域文案（无权限/非法状态/
 *     状态机拒绝——后端状态机判定前端不本地编合法迁移）。
 *   - target 为 DefectStatus 枚举名（OPEN/FIXING/VERIFYING/CLOSED）。
 *   - 成功态返回后端 row 投影（status 以后端返字段为准）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { defectTransition, type DefectTransitionResponse } from '../defecttransition/defecttransition.api';

export default function DefectTransitionPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [target, setTarget] = useState('FIXING');
  const [result, setResult] = useState<DefectTransitionResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await defectTransition(token, code, { target });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="defect-transition-page">
      <h1>缺陷状态迁移</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="defect-transition-form" aria-label="缺陷状态迁移">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            缺陷码
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            目标状态
            <select value={target} onChange={(e) => setTarget(e.target.value)}>
              <option value="OPEN">OPEN（打开）</option>
              <option value="FIXING">FIXING（修复中）</option>
              <option value="VERIFYING">VERIFYING（待验证）</option>
              <option value="CLOSED">CLOSED（已关闭）</option>
            </select>
          </label>
          <button type="submit" disabled={busy}>
            迁移状态
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              缺陷 <strong>{result.code}</strong> 当前状态：<strong>{result.status}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
