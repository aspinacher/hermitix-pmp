/**
 * ReleaseExecutePage.tsx —— 「发布执行」页（FR-M15 / G177 CRUD 批次续）。
 *
 * 口径：
 *   - 执行为后端写操作（release:write 权限判定在后端，发布域按项目维度）：前端不本地补偿。
 *   - 表单纯字段（发布单码）——端点无请求体（契约真源）。
 *   - 403/409 透出领域文案（无权限/状态机拒绝——发布执行由后端状态机判定，前端不本地
 *     编合法执行）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { releaseExecute, type ReleaseExecuteResponse } from '../releaseexecute/releaseexecute.api';

export default function ReleaseExecutePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [result, setResult] = useState<ReleaseExecuteResponse | null>(null);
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
      const data = await releaseExecute(token, code);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="release-execute-page">
      <h1>发布执行</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="release-execute-form" aria-label="发布执行">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            发布单码
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            执行发布
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              发布单 <strong>{result.code}</strong> 当前状态：<strong>{result.status}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
