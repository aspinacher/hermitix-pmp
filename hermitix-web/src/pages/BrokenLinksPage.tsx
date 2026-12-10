/**
 * BrokenLinksPage.tsx —— 「追溯断链」页（FR-M20 追溯 / G77 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（trace:read 权限判定在后端）：前端不本地补偿。
 *   - 空列表＝无断链正常业务态（200 空数组，禁误报「数据未初始化」）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { brokenLinkList, type BrokenLinkRow } from '../brokenlinks/brokenlinks.api';

export default function BrokenLinksPage(): React.JSX.Element {
  const { token } = useAuth();
  const [rows, setRows] = useState<readonly BrokenLinkRow[]>([]);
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
        const list = await brokenLinkList(token);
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
    <main className="broken-links-page">
      <h1>追溯断链</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : (
        <section className="broken-link-list" aria-label="断链明细">
          {loading ? (
            <p className="loading">加载中…</p>
          ) : rows.length === 0 ? (
            <p className="empty">无断链（追溯链完整）</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>来源</th>
                  <th>类型</th>
                  <th>目标</th>
                  <th>断链原因</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row, index) => (
                  <tr key={`${row.source}:${row.target}:${index}`}>
                    <td>{row.source}</td>
                    <td>{row.kind}</td>
                    <td>{row.target}</td>
                    <td>{row.reason}</td>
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
