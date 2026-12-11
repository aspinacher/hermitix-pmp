/**
 * AutomationRunCreatePage.tsx —— 「自动化执行登记」页（FR-M21 / G131 CRUD 批次续）。
 *
 * 口径：
 *   - 登记为后端写操作（automation:write 权限判定在后端，写入留痕）：前端不本地补偿。
 *   - 表单六字段（执行标识/规格编号/触发方式/判定/重试策略可空/尝试次数可空——
 *     空值不发送字段交由后端兜底）；403/409 透出领域文案（无权限/对象不存在/重复）。
 *   - 成功态返回版本/判定/flaky 备注（flaky 备注由后端判定，前端只展示）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { automationRunCreate, type AutomationRunCreateResponse } from '../automationrun/automationrun.api';

export default function AutomationRunCreatePage(): React.JSX.Element {
  const { token } = useAuth();
  const [id, setId] = useState('');
  const [specCode, setSpecCode] = useState('');
  const [trigger, setTrigger] = useState('手动');
  const [verdict, setVerdict] = useState('PASS');
  const [retryPolicy, setRetryPolicy] = useState('');
  const [attempt, setAttempt] = useState('1');
  const [result, setResult] = useState<AutomationRunCreateResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || id === '' || specCode === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const attemptValue = Number.parseInt(attempt, 10);
      const data = await automationRunCreate(token, {
        id,
        specCode,
        trigger,
        verdict,
        retryPolicy: retryPolicy === '' ? null : retryPolicy,
        attempt: Number.isNaN(attemptValue) ? null : attemptValue,
      });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="automation-run-create-page">
      <h1>自动化执行登记</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="automation-run-create-form" aria-label="自动化执行登记">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            执行标识
            <input value={id} onChange={(e) => setId(e.target.value)} required />
          </label>
          <label>
            规格编号
            <input value={specCode} onChange={(e) => setSpecCode(e.target.value)} required />
          </label>
          <label>
            触发方式
            <select value={trigger} onChange={(e) => setTrigger(e.target.value)}>
              <option value="手动">手动</option>
              <option value="流水线">流水线</option>
            </select>
          </label>
          <label>
            判定
            <select value={verdict} onChange={(e) => setVerdict(e.target.value)}>
              <option value="PASS">PASS</option>
              <option value="FAIL">FAIL</option>
            </select>
          </label>
          <label>
            重试策略（可空）
            <input value={retryPolicy} onChange={(e) => setRetryPolicy(e.target.value)} />
          </label>
          <label>
            尝试次数（可空）
            <input value={attempt} onChange={(e) => setAttempt(e.target.value)} />
          </label>
          <button type="submit" disabled={busy}>
            登记执行
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已登记执行 <strong>{result.id}</strong>（规格版本 v{result.specVersion} · 判定 {result.verdict}）
            </p>
            {result.flakyNote !== '' ? (
              <p className="flaky-note">flaky 备注：{result.flakyNote}</p>
            ) : null}
          </div>
        ) : null}
      </section>
    </main>
  );
}
