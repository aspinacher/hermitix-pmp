/**
 * PerfReportPage.tsx —— 「性能报告提交」页（FR-M15 / G117 CRUD 批次续）。
 *
 * 口径：
 *   - 提交为后端写操作（performance:write 权限判定在后端，演练留痕）：前端不本地补偿。
 *   - 表单三字段（报告编号/执行编号/报告摘要多行）。
 *   - 403/409 透出领域文案（无权限/重复/执行不存在）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { perfReportSubmit, type PerfReportResponse } from '../perfreport/perfreport.api';

export default function PerfReportPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [runId, setRunId] = useState('');
  const [summary, setSummary] = useState('');
  const [result, setResult] = useState<PerfReportResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || runId === '' || summary === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await perfReportSubmit(token, { code, runId, summary });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="perf-report-page">
      <h1>性能报告提交</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="perf-report-form" aria-label="性能报告提交">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            报告编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            执行编号
            <input value={runId} onChange={(e) => setRunId(e.target.value)} required />
          </label>
          <label>
            报告摘要
            <textarea value={summary} onChange={(e) => setSummary(e.target.value)} required rows={5} />
          </label>
          <button type="submit" disabled={busy}>
            提交报告
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已提交：<strong>{result.code}</strong>（锚定执行 {result.runId}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
