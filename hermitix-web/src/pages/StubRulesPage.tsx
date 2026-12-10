/**
 * StubRulesPage.tsx —— 「挡板匹配规则计数」页（FR-M16 挡板联调 / G73 前端切片）。
 *
 * 口径：
 *   - 计数为后端返回结果（stub:read 权限判定在后端）：前端不本地补偿。
 *   - **明细限制（后端现状）**：端点只返回计数（items 与 total 均为数量），
 *     前端只能展示计数卡——明细列表待后端投影扩展（诚实登记，同计数页口径）。
 *   - 409（挡板不存在）透出领域文案。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { stubRules, type StubRulesResponse } from '../stub/stub.api';

export default function StubRulesPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [count, setCount] = useState<StubRulesResponse | null>(null);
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
      const data = await stubRules(token, code);
      setCount(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="stub-rules-page">
      <h1>挡板匹配规则</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="stub-rules-query" aria-label="挡板规则计数查询">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            挡板编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            查询规则计数
          </button>
        </form>
        {count !== null ? (
          <div className="count-card">
            <span className="count-label">挡板 {code} 匹配规则计数</span>
            <span className="count-value">{String(count.total)}</span>
          </div>
        ) : null}
      </section>
    </main>
  );
}
