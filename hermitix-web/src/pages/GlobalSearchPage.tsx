/**
 * GlobalSearchPage.tsx —— 「全局搜索」页（FR-M19 全局搜索 / G75 前端切片）。
 *
 * 口径：
 *   - 结果为后端返回（trace:read 权限判定在后端；FR-M19 无权限内容不出现在结果
 *     与计数中——裁剪在后端）：前端不本地补偿。
 *   - 搜索表单：输入关键词→命中列表（域/编号/标题/片段）。
 *   - 空列表＝无命中正常业务态（200 空数组）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { globalSearch, type SearchHitRow } from '../search/search.api';

export default function GlobalSearchPage(): React.JSX.Element {
  const { token } = useAuth();
  const [q, setQ] = useState('');
  const [rows, setRows] = useState<readonly SearchHitRow[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSearch(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || q === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setRows(null);
    try {
      const data = await globalSearch(token, q);
      setRows(data.items);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="global-search-page">
      <h1>全局搜索</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="search-query" aria-label="全局搜索">
        <form onSubmit={(e) => void onSearch(e)}>
          <label>
            关键词
            <input value={q} onChange={(e) => setQ(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            搜索
          </button>
        </form>
        {rows !== null ? (
          rows.length === 0 ? (
            <p className="empty">无命中</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>域</th>
                  <th>编号</th>
                  <th>标题</th>
                  <th>片段</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={`${row.domain}:${row.code}`}>
                    <td>{row.domain}</td>
                    <td>{row.code}</td>
                    <td>{row.title}</td>
                    <td>{row.snippet ?? '—'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )
        ) : null}
      </section>
    </main>
  );
}
