/**
 * CharterPage.tsx —— 「立项单列表」页（FR-M06 / G54 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（charter:read 权限判定在后端）：前端不本地补偿。
 *   - 空态（409 数据未初始化）与错误态 fail-closed 显式呈现（禁留白屏）。
 *   - 状态着色按后端 label（立项状态语义由后端真源）。
 */

import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { charterList, type CharterRow } from '../charters/charters.api';

export default function CharterPage(): React.JSX.Element {
  const { token } = useAuth();
  const [rows, setRows] = useState<readonly CharterRow[]>([]);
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
        const list = await charterList(token);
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
    <main className="charter-page">
      <h1>立项单列表</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : (
        <section className="charter-list" aria-label="立项单明细">
          {loading ? (
            <p className="loading">加载中…</p>
          ) : rows.length === 0 ? (
            <p className="empty">暂无立项单</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>编号</th>
                  <th>名称</th>
                  <th>负责人</th>
                  <th>状态</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.code}>
                    <td>{row.code}</td>
                    <td>{row.name}</td>
                    <td>{row.owner}</td>
                    <td>{row.status}</td>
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
