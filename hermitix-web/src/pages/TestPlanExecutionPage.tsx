/**
 * TestPlanExecutionPage.tsx —— 「计划执行登记」页（FR-M09 / G157 CRUD 批次续）。
 *
 * 口径：
 *   - 登记为后端写操作（plan:write 权限判定在后端）：前端不本地补偿。
 *   - 表单五字段（计划码/执行标识/用例码/执行人/判定下拉）；403/409 透出领域文案。
 *   - verdict 为 ExecutionVerdict 枚举名（PASSED/FAILED/BLOCKED/SKIPPED——后端
 *     valueOf 校验非法值 409）。
 *   - 成功态返回判定 label（后端状态机判定）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { testPlanExecutionRecord, type TestPlanExecutionResponse } from '../testplanexecution/testplanexecution.api';

export default function TestPlanExecutionPage(): React.JSX.Element {
  const { token } = useAuth();
  const [planCode, setPlanCode] = useState('');
  const [id, setId] = useState('');
  const [caseCode, setCaseCode] = useState('');
  const [executor, setExecutor] = useState('');
  const [verdict, setVerdict] = useState('PASSED');
  const [result, setResult] = useState<TestPlanExecutionResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || planCode === '' || id === '' || caseCode === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await testPlanExecutionRecord(token, planCode, { id, caseCode, verdict, executor });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="testplan-execution-page">
      <h1>计划执行登记</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="testplan-execution-form" aria-label="计划执行登记">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            计划码
            <input value={planCode} onChange={(e) => setPlanCode(e.target.value)} required />
          </label>
          <label>
            执行标识
            <input value={id} onChange={(e) => setId(e.target.value)} required />
          </label>
          <label>
            用例码
            <input value={caseCode} onChange={(e) => setCaseCode(e.target.value)} required />
          </label>
          <label>
            执行人
            <input value={executor} onChange={(e) => setExecutor(e.target.value)} required />
          </label>
          <label>
            判定
            <select value={verdict} onChange={(e) => setVerdict(e.target.value)}>
              <option value="PASSED">PASSED（通过）</option>
              <option value="FAILED">FAILED（失败）</option>
              <option value="BLOCKED">BLOCKED（阻塞）</option>
              <option value="SKIPPED">SKIPPED（跳过）</option>
            </select>
          </label>
          <button type="submit" disabled={busy}>
            登记执行
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已登记执行 <strong>{result.id}</strong>（用例 {result.caseCode} · 判定 {result.verdict}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
