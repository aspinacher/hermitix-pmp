/**
 * AccessPoliciesPage.tsx —— 「访问策略计数」页（FR-M04 访问策略 / G71 前端切片）。
 *
 * 口径：
 *   - 计数为后端返回结果（accesspolicy:read 权限判定在后端）：前端不本地补偿。
 *   - **明细限制（后端现状）**：端点只返回计数（items 与 total 均为数量），
 *     前端只能展示计数卡——明细列表待后端投影扩展（诚实登记，同计数页口径）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { accessPolicyCount, type AccessPolicyCountResponse } from '../accesspolicy/accesspolicy.api';

export default function AccessPoliciesPage(): React.JSX.Element {
  const { token } = useAuth();
  const [count, setCount] = useState<AccessPolicyCountResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    async function load(): Promise<void> {
      if (token === null) {
        return;
      }
      setLoading(true);
      setError(null);
      try {
        const data = await accessPolicyCount(token);
        if (cancelled) {
          return;
        }
        setCount(data);
      } catch (err) {
        if (cancelled) {
          return;
        }
        setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
      } finally {
        if (!cancelled) {
          setLoading(false);
        }
      }
    }
    void load();
    return () => {
      cancelled = true;
    };
  }, [token]);

  return (
    <main className="access-policies-page">
      <h1>访问策略</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : (
        <section className="policy-count" aria-label="策略计数">
          {loading ? (
            <p className="loading">加载中…</p>
          ) : count === null ? (
            <p className="empty">暂无策略数据</p>
          ) : (
            <div className="count-card">
              <span className="count-label">访问策略计数</span>
              <span className="count-value">{String(count.total)}</span>
            </div>
          )}
        </section>
      )}
    </main>
  );
}
