/**
 * RecommendationsPage.tsx —— 「精准测试推荐」页（FR-M24 / G66 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（precision:read 权限判定在后端）：前端不本地补偿。
 *   - 空列表＝正常业务态（200 空数组——推荐集按需生成，无变更即无推荐）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { recommendationList, type RecommendationRow } from '../precision/precision.api';

export default function RecommendationsPage(): React.JSX.Element {
  const { token } = useAuth();
  const [rows, setRows] = useState<readonly RecommendationRow[]>([]);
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
        const list = await recommendationList(token);
        if (cancelled) {
          return;
        }
        setRows(list.items);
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
    <main className="recommendations-page">
      <h1>精准测试推荐</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : (
        <section className="recommendation-list" aria-label="推荐明细">
          {loading ? (
            <p className="loading">加载中…</p>
          ) : rows.length === 0 ? (
            <p className="empty">暂无推荐（推荐集按需生成，无变更即无推荐）</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>编号</th>
                  <th>变更引用</th>
                  <th>状态</th>
                  <th>失败备注</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.code}>
                    <td>{row.code}</td>
                    <td>{row.changeRef}</td>
                    <td>{row.status}</td>
                    <td>{row.failNote ?? '—'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </section>
      )}
    </main>
  );
}
