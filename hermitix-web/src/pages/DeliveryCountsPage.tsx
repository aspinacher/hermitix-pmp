/**
 * DeliveryCountsPage.tsx —— 「我的送达计数」页（FR-M13 送达个人域 / G69 前端切片）。
 *
 * 口径：
 *   - 送达个人域：按当前登录用户名（useAuth().username）作为 recipient 查询——
 *     前端不查别人的送达计数（投递与已读回执需 write 权限，本页只读）。
 *   - 0 计数＝正常业务态，禁误报「数据未初始化」。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { deliveryCounts, type DeliveryCountsResponse } from '../delivery/delivery.api';

export default function DeliveryCountsPage(): React.JSX.Element {
  const { token, username } = useAuth();
  const [counts, setCounts] = useState<DeliveryCountsResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    async function load(): Promise<void> {
      if (token === null || username === null) {
        return;
      }
      setLoading(true);
      setError(null);
      try {
        const data = await deliveryCounts(token, username);
        if (cancelled) {
          return;
        }
        setCounts(data);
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
  }, [token, username]);

  return (
    <main className="delivery-counts-page">
      <h1>我的送达</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : (
        <section className="delivery-counts" aria-label="送达计数">
          {loading ? (
            <p className="loading">加载中…</p>
          ) : counts === null ? (
            <p className="empty">暂无送达数据</p>
          ) : (
            <ul className="count-cards">
              <li className="count-card">
                <span className="count-label">送达总数</span>
                <span className="count-value">{String(counts.total)}</span>
              </li>
              <li className="count-card">
                <span className="count-label">已读</span>
                <span className="count-value">{String(counts.read)}</span>
              </li>
              <li className="count-card">
                <span className="count-label">未读</span>
                <span className="count-value">{String(counts.unread)}</span>
              </li>
            </ul>
          )}
        </section>
      )}
    </main>
  );
}
