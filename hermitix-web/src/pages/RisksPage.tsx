/**
 * RisksPage.tsx —— 「风险计数」页（FR-M26 / G57 前端切片）。
 *
 * 口径：
 *   - 计数为后端条目裁剪结果（FR-M27）：前端不做二次过滤、不做计数补偿。
 *   - 空列表＝正常业务态（200），禁误报「数据未初始化」。
 *   - **明细限制（后端现状）**：端点只返回计数（items 与 total 均为数量），
 *     前端只能展示计数卡——明细列表待后端投影扩展（登记遗留）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { riskCount, type RiskCountResponse } from '../risks/risks.api';

export default function RisksPage(): React.JSX.Element {
  const { token } = useAuth();
  const [count, setCount] = useState<RiskCountResponse | null>(null);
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
        const data = await riskCount(token);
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
    <main className="risks-page">
      <h1>风险清单</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : (
        <section className="risk-count" aria-label="风险计数">
          {loading ? (
            <p className="loading">加载中…</p>
          ) : count === null ? (
            <p className="empty">暂无风险数据</p>
          ) : (
            <div className="count-card">
              <span className="count-label">可见项目内风险计数</span>
              <span className="count-value">{String(count.total)}</span>
            </div>
          )}
        </section>
      )}
    </main>
  );
}
