/**
 * TestPlanCompletePage.tsx —— 「计划完成」页（FR-M09 / G158 CRUD 批次续）。
 *
 * 口径：
 *   - 完成为后端写操作（plan:write 权限判定在后端，关键状态变更）：前端不本地补偿。
 *   - 表单单字段（计划码）——端点无请求体（契约真源）。
 *   - 403/409 透出领域文案（无权限/状态机拒绝——后端状态机判定前端不本地编合法完成）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { testPlanComplete, type TestPlanCompleteResponse } from '../testplancomplete/testplancomplete.api';

export default function TestPlanCompletePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [result, setResult] = useState<TestPlanCompleteResponse | null>(null);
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
      const data = await testPlanComplete(token, code);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="testplan-complete-page">
      <h1>计划完成</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="testplan-complete-form" aria-label="计划完成">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            计划码
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            完成计划
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              计划 <strong>{result.code}</strong> 当前状态：<strong>{result.status}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
