/**
 * AcceptanceReopenPage.tsx —— 「验收重开」页（FR-M15 / G181 CRUD 批次续）。
 *
 * 口径：
 *   - 重开为后端写操作（release:write 权限判定在后端，发布域按项目维度）：前端不本地补偿。
 *   - 表单两字段（验收单码/需求码）——端点无请求体（契约真源）。
 *   - 403/409 透出领域文案（无权限/状态机拒绝——重开由后端状态机判定，前端不本地
 *     编合法重开）。
 *   - 成功态返回验收单与需求两端回显。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { acceptanceReopen, type AcceptanceReopenResponse } from '../acceptancereopen/acceptancereopen.api';

export default function AcceptanceReopenPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [req, setReq] = useState('');
  const [result, setResult] = useState<AcceptanceReopenResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || req === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await acceptanceReopen(token, code, req);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="acceptance-reopen-page">
      <h1>验收重开</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="acceptance-reopen-form" aria-label="验收重开">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            验收单码
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            需求码
            <input value={req} onChange={(e) => setReq(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            重开验收
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              验收单 <strong>{result.acceptance}</strong> 需求 <strong>{result.requirement}</strong> 已重开
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
