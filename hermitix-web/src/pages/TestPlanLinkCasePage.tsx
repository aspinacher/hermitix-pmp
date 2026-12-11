/**
 * TestPlanLinkCasePage.tsx —— 「计划关联用例」页（FR-M09 / G156 CRUD 批次续）。
 *
 * 口径：
 *   - 关联为后端写操作（plan:write 权限判定在后端）：前端不本地补偿。
 *   - 表单两字段（计划码/用例码）；403/409 透出领域文案（无权限/重复）。
 *   - 成功态返回两端回显（后端关联判定）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { testPlanLinkCase, type TestPlanLinkCaseResponse } from '../testplanlinkcase/testplanlinkcase.api';

export default function TestPlanLinkCasePage(): React.JSX.Element {
  const { token } = useAuth();
  const [planCode, setPlanCode] = useState('');
  const [caseCode, setCaseCode] = useState('');
  const [result, setResult] = useState<TestPlanLinkCaseResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || planCode === '' || caseCode === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await testPlanLinkCase(token, planCode, caseCode);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="testplan-linkcase-page">
      <h1>计划关联用例</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="testplan-linkcase-form" aria-label="计划关联用例">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            计划码
            <input value={planCode} onChange={(e) => setPlanCode(e.target.value)} required />
          </label>
          <label>
            用例码
            <input value={caseCode} onChange={(e) => setCaseCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            关联用例
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              计划 <strong>{result.plan}</strong> 已关联用例 <strong>{result.case_}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
