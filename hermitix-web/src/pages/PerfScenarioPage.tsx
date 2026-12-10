/**
 * PerfScenarioPage.tsx —— 「性能场景创建」页（FR-M15 / G111 CRUD 批次续）。
 *
 * 口径：
 *   - 创建为后端写操作（performance:write 权限判定在后端，演练留痕）：前端不本地补偿。
 *   - 表单五字段（编号/名称/脚本码/并发线程数/持续秒数）；403/409 透出领域文案。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { perfScenarioCreate, type PerfScenarioResponse } from '../perfscenario/perfscenario.api';

export default function PerfScenarioPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [scriptCode, setScriptCode] = useState('');
  const [threadCount, setThreadCount] = useState('1');
  const [durationSeconds, setDurationSeconds] = useState('60');
  const [result, setResult] = useState<PerfScenarioResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || name === '' || scriptCode === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await perfScenarioCreate(token, {
        code,
        name,
        scriptCode,
        threadCount: Number.parseInt(threadCount, 10) || 1,
        durationSeconds: Number.parseInt(durationSeconds, 10) || 60,
      });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="perf-scenario-page">
      <h1>性能场景创建</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="perf-scenario-form" aria-label="性能场景创建">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            场景编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            场景名称
            <input value={name} onChange={(e) => setName(e.target.value)} required />
          </label>
          <label>
            脚本编号
            <input value={scriptCode} onChange={(e) => setScriptCode(e.target.value)} required />
          </label>
          <label>
            并发线程数
            <input value={threadCount} onChange={(e) => setThreadCount(e.target.value)} />
          </label>
          <label>
            持续秒数
            <input value={durationSeconds} onChange={(e) => setDurationSeconds(e.target.value)} />
          </label>
          <button type="submit" disabled={busy}>
            创建场景
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已创建：<strong>{result.code}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
