/**
 * RequirementsPage.tsx —— 「需求列表」页（FR-M06 / G55 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（requirement:read 权限判定在后端）：前端不本地补偿。
 *   - 空列表＝正常业务态（200 空数组），禁误报「数据未初始化」。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { requirementList, type RequirementRow } from '../requirements/requirements.api';

export default function RequirementsPage(): React.JSX.Element {
  const { token } = useAuth();
  const [rows, setRows] = useState<readonly RequirementRow[]>([]);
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
        const list = await requirementList(token);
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
    <main className="requirements-page">
      <h1>需求列表</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : (
        <section className="requirement-list" aria-label="需求明细">
          {loading ? (
            <p className="loading">加载中…</p>
          ) : rows.length === 0 ? (
            <p className="empty">暂无需求</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>编号</th>
                  <th>标题</th>
                  <th>层级</th>
                  <th>状态</th>
                  <th>提议人</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.code}>
                    <td>{row.code}</td>
                    <td>{row.title}</td>
                    <td>{row.level}</td>
                    <td>{row.status}</td>
                    <td>{row.proposer ?? '—'}</td>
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
