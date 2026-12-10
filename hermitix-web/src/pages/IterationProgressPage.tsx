/**
 * IterationProgressPage.tsx —— 「迭代进度查询」页（FR-M16 / G64 前端切片）。
 *
 * 口径：
 *   - 进度为后端计算结果（collab:read 权限判定在后端）：前端不本地补偿。
 *   - 查询表单：输入迭代编号→查进度（0-100）；409（对象不存在）透出领域文案。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { iterationProgress, type IterationProgressResponse } from '../collab/collab.api';

export default function IterationProgressPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [result, setResult] = useState<IterationProgressResponse | null>(null);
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
      const data = await iterationProgress(token, code);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="iteration-progress-page">
      <h1>迭代进度查询</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="progress-query" aria-label="迭代进度查询">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            迭代编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            查询进度
          </button>
        </form>
        {result !== null ? (
          <div className="count-card">
            <span className="count-label">迭代 {result.iteration} 完成进度</span>
            <span className="count-value">{String(result.progress)}%</span>
          </div>
        ) : null}
      </section>
    </main>
  );
}
