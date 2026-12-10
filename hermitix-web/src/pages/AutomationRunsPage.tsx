/**
 * AutomationRunsPage.tsx —— 「自动化执行计数」页（FR-M21 / G87 前端切片）。
 *
 * 口径：
 *   - 计数为后端返回结果（automation:read 权限判定在后端）：前端不本地补偿。
 *   - **明细限制（后端现状）**：端点只返回计数（items 与 total 均为数量），
 *     前端只能展示计数卡——明细列表待后端投影扩展（诚实登记，同计数页口径）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { automationRuns, type AutomationRunsResponse } from '../automationruns/automationruns.api';

export default function AutomationRunsPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [count, setCount] = useState<AutomationRunsResponse | null>(null);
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
      const data = await automationRuns(token, code);
      setCount(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="automation-runs-page">
      <h1>自动化执行</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="automation-runs-query" aria-label="自动化执行计数查询">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            规格编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            查询执行计数
          </button>
        </form>
        {count !== null ? (
          <div className="count-card">
            <span className="count-label">规格 {code} 自动化执行计数</span>
            <span className="count-value">{String(count.total)}</span>
          </div>
        ) : null}
      </section>
    </main>
  );
}
