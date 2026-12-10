/**
 * PlanProgressPage.tsx —— 「测试计划进度」页（FR-M09 计划进度 / G84 前端切片）。
 *
 * 口径：
 *   - 进度为后端计算结果（plan:read 权限判定在后端）：前端不本地补偿。
 *   - 查询表单：输入计划编号→四计数卡（总用例/已执行/通过/失败）＋全部执行标志。
 *   - 409（计划不存在）透出领域文案。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { planProgress, type PlanProgressResponse } from '../planprogress/planprogress.api';

export default function PlanProgressPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [result, setResult] = useState<PlanProgressResponse | null>(null);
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
      const data = await planProgress(token, code);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="plan-progress-page">
      <h1>测试计划进度</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="plan-progress-query" aria-label="计划进度查询">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            计划编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            查询进度
          </button>
        </form>
        {result !== null ? (
          <ul className="count-cards">
            <li className="count-card">
              <span className="count-label">总用例</span>
              <span className="count-value">{String(result.totalCases)}</span>
            </li>
            <li className="count-card">
              <span className="count-label">已执行</span>
              <span className="count-value">{String(result.executedCases)}</span>
            </li>
            <li className="count-card">
              <span className="count-label">通过</span>
              <span className="count-value">{String(result.passed)}</span>
            </li>
            <li className="count-card">
              <span className="count-label">失败</span>
              <span className="count-value">{String(result.failed)}</span>
            </li>
          </ul>
        ) : null}
        {result !== null ? (
          <p className="plan-progress-flag">
            全部执行：{result.allExecuted ? '是' : '否'}
          </p>
        ) : null}
      </section>
    </main>
  );
}
