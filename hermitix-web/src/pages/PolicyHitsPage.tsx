/**
 * PolicyHitsPage.tsx —— 「策略命中计数」页（FR-M04 访问策略 / G92 前端切片）。
 *
 * 口径：
 *   - 计数为后端返回结果（accesspolicy:read 权限判定在后端）：前端不本地补偿。
 *   - **明细限制（后端现状）**：端点只返回计数（items 与 total 均为数量），
 *     前端只能展示计数卡——明细列表待后端投影扩展（诚实登记，同计数页口径）。
 *   - 定义/改效果/评估需 accesspolicy:write——本页只读，不触发写操作。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { policyHits, type PolicyHitsResponse } from '../policyhits/policyhits.api';

export default function PolicyHitsPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [count, setCount] = useState<PolicyHitsResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onQuery(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setCount(null);
    try {
      const data = await policyHits(token, code);
      setCount(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="policy-hits-page">
      <h1>策略命中</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="policy-hits-query" aria-label="策略命中计数查询">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            策略编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            查询命中计数
          </button>
        </form>
        {count !== null ? (
          <div className="count-card">
            <span className="count-label">策略 {code} 命中计数</span>
            <span className="count-value">{String(count.total)}</span>
          </div>
        ) : null}
      </section>
    </main>
  );
}
