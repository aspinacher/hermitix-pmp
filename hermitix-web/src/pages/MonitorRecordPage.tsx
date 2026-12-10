/**
 * MonitorRecordPage.tsx —— 「性能监控采样记录」页（FR-M15 / G114 CRUD 批次续）。
 *
 * 口径：
 *   - 记录为后端写操作（performance:write 权限判定在后端，演练留痕）：前端不本地补偿。
 *   - 表单五字段（采样标识/执行编号/TPS/平均响应 ms/错误数）。
 *   - 403/409 透出领域文案（无权限/对象不存在/重复）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { monitorRecord, type MonitorRecordResponse } from '../monitorrecord/monitorrecord.api';

export default function MonitorRecordPage(): React.JSX.Element {
  const { token } = useAuth();
  const [id, setId] = useState('');
  const [runId, setRunId] = useState('');
  const [tps, setTps] = useState('0');
  const [avgResponseMs, setAvgResponseMs] = useState('0');
  const [errorCount, setErrorCount] = useState('0');
  const [result, setResult] = useState<MonitorRecordResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || id === '' || runId === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await monitorRecord(token, {
        id,
        runId,
        tps: Number.parseInt(tps, 10) || 0,
        avgResponseMs: Number.parseInt(avgResponseMs, 10) || 0,
        errorCount: Number.parseInt(errorCount, 10) || 0,
      });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="monitor-record-page">
      <h1>性能监控采样记录</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="monitor-record-form" aria-label="监控采样记录">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            采样标识
            <input value={id} onChange={(e) => setId(e.target.value)} required />
          </label>
          <label>
            执行编号
            <input value={runId} onChange={(e) => setRunId(e.target.value)} required />
          </label>
          <label>
            TPS
            <input value={tps} onChange={(e) => setTps(e.target.value)} />
          </label>
          <label>
            平均响应（ms）
            <input value={avgResponseMs} onChange={(e) => setAvgResponseMs(e.target.value)} />
          </label>
          <label>
            错误数
            <input value={errorCount} onChange={(e) => setErrorCount(e.target.value)} />
          </label>
          <button type="submit" disabled={busy}>
            记录采样
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已记录：<strong>{result.id}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
