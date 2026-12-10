/**
 * IntegrationKeysPage.tsx —— 「集成密钥计数」页（FR-M29 开放集成 / G93 前端切片）。
 *
 * 口径：
 *   - 计数为后端返回结果（openintegration:read 权限判定在后端）：前端不本地补偿。
 *   - **明细限制（后端现状）**：端点只返回计数（items 与 total 均为数量），
 *     前端只能展示计数卡——明细列表待后端投影扩展（诚实登记，同计数页口径）。
 *   - 签发/验证/Webhook 投递/重投/缺陷同步需 write——本页只读，不触发写操作。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { integrationKeys, type IntegrationKeysResponse } from '../integrationkeys/integrationkeys.api';

export default function IntegrationKeysPage(): React.JSX.Element {
  const { token } = useAuth();
  const [count, setCount] = useState<IntegrationKeysResponse | null>(null);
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
        const data = await integrationKeys(token);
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
    <main className="integration-keys-page">
      <h1>集成密钥</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : (
        <section className="integration-keys-count" aria-label="密钥计数">
          {loading ? (
            <p className="loading">加载中…</p>
          ) : count === null ? (
            <p className="empty">暂无密钥数据</p>
          ) : (
            <div className="count-card">
              <span className="count-label">API Key 计数</span>
              <span className="count-value">{String(count.total)}</span>
            </div>
          )}
        </section>
      )}
    </main>
  );
}
