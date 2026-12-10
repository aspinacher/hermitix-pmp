/**
 * StubControlPage.tsx —— 「挡板启动/停机」页（FR-M16 / G112 CRUD 批次续）。
 *
 * 口径：
 *   - 启动/停机为后端运行态变更（stub:write 权限判定在后端，均留痕）：前端不本地补偿。
 *   - 表单一字段（挡板编号）＋两操作按钮（启动/停机）；403/409 透出领域文案。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { stubStart, stubStop, type StubControlResponse } from '../stubcontrol/stubcontrol.api';

export default function StubControlPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [result, setResult] = useState<StubControlResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onStart(): Promise<void> {
    if (token === null || code === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await stubStart(token, code);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  async function onStop(): Promise<void> {
    if (token === null || code === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await stubStop(token, code);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="stub-control-page">
      <h1>挡板启动/停机</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="stub-control-form" aria-label="挡板启动停机">
        <form onSubmit={(e) => void e.preventDefault()}>
          <label>
            挡板编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="button" disabled={busy} onClick={() => void onStart()}>
            启动挡板
          </button>
          <button type="button" disabled={busy} onClick={() => void onStop()}>
            停机挡板
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              挡板 <strong>{result.code}</strong> 当前状态：<strong>{result.state}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
