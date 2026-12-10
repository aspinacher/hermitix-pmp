/**
 * TraceMatrixPage.tsx —— 「追溯矩阵」页（FR-M20 追溯 / G70 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（trace:read 权限判定在后端）：前端不本地补偿。
 *   - 空态（409 数据未初始化——矩阵空＝拆分级联失效）与错误态显式呈现（禁留白屏）。
 *   - 一致性标志（consistent）显式呈现（真/假由后端真源）。
 */

import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { traceMatrix, type TraceMatrixRow } from '../trace/trace.api';

export default function TraceMatrixPage(): React.JSX.Element {
  const { token } = useAuth();
  const [rows, setRows] = useState<readonly TraceMatrixRow[]>([]);
  const [consistent, setConsistent] = useState<boolean | null>(null);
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
        const data = await traceMatrix(token);
        if (cancelled) {
          return;
        }
        setRows(data.items);
        setConsistent(data.consistent);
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
    <main className="trace-matrix-page">
      <h1>追溯矩阵</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : (
        <section className="trace-matrix" aria-label="追溯矩阵明细">
          {consistent !== null ? (
            <p className="matrix-consistent">
              一致性：{consistent ? '一致' : '存在断链'}
            </p>
          ) : null}
          {loading ? (
            <p className="loading">加载中…</p>
          ) : rows.length === 0 ? (
            <p className="empty">暂无追溯条目</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>需求</th>
                  <th>引用方</th>
                  <th>基线</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.requirement}>
                    <td>{row.requirement}</td>
                    <td>{row.referencedBy.length === 0 ? '—' : row.referencedBy.join('、')}</td>
                    <td>{row.baselines.length === 0 ? '—' : row.baselines.join('、')}</td>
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
