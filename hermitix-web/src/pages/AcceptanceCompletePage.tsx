/**
 * AcceptanceCompletePage.tsx —— 「验收完成」页（FR-M15 / G183 CRUD 批次续）。
 *
 * 口径：
 *   - 完成为后端写操作（release:write 权限判定在后端，发布域按项目维度）：前端不本地补偿。
 *   - 表单纯字段（验收单码）——端点无请求体（契约真源）。
 *   - 403/409 透出领域文案（无权限/状态机拒绝——完成由后端状态机判定，前端不本地
 *     编合法完成）。
 *   - 成功态返回验收单码与完成布尔（后端状态机判定）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { acceptanceComplete, type AcceptanceCompleteResponse } from '../acceptancecomplete/acceptancecomplete.api';

export default function AcceptanceCompletePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [result, setResult] = useState<AcceptanceCompleteResponse | null>(null);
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
      const data = await acceptanceComplete(token, code);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="acceptance-complete-page">
      <h1>验收完成</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="acceptance-complete-form" aria-label="验收完成">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            验收单码
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            完成验收
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              验收单 <strong>{result.code}</strong> 当前状态：{result.completed ? '已完成' : '未完成'}
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
