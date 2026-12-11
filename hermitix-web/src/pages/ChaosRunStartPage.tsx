/**
 * ChaosRunStartPage.tsx —— 「混沌执行发起」页（FR-M20 / G162 CRUD 批次续）。
 *
 * 口径：
 *   - 发起为后端写操作（chaos:write 高危写权限判定在后端）：前端不本地补偿。
 *   - 表单两字段（执行标识/注入节点）——runId 形如「场景码/执行码」，后端按前缀解析场景码；
 *     前端不本地拼接或校验该格式。
 *   - 403/409 透出领域文案（无权限/对象不存在——场景解析失败由后端 409 拒绝）。
 *   - 成功态返回执行标识与后端初始状态（state 以后端返字段为准）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { chaosRunStart, type ChaosRunStartResponse } from '../chaosrunstart/chaosrunstart.api';

export default function ChaosRunStartPage(): React.JSX.Element {
  const { token } = useAuth();
  const [runId, setRunId] = useState('');
  const [injectionNode, setInjectionNode] = useState('');
  const [result, setResult] = useState<ChaosRunStartResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || runId === '' || injectionNode === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await chaosRunStart(token, { runId, injectionNode });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="chaos-runstart-page">
      <h1>混沌执行发起</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="chaos-runstart-form" aria-label="混沌执行发起">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            执行标识（场景码/执行码）
            <input value={runId} onChange={(e) => setRunId(e.target.value)} required />
          </label>
          <label>
            注入节点
            <input value={injectionNode} onChange={(e) => setInjectionNode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            发起执行
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已发起执行 <strong>{result.id}</strong>（初始状态 {result.state}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
