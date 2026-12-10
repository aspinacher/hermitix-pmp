/**
 * DefectsPage.tsx —— 「缺陷列表」页（FR-M11 / G46 前端切片）。
 *
 * 口径：
 *   - 列表/统计均为后端读裁剪结果（FR-M19＋FR-M27）：前端不做二次过滤、
 *     不对 403 做本地补偿（禁自行过滤与计数补偿）。
 *   - 严重度筛选仅影响明细展示，统计卡保持全量口径（与原型筛选落池一致）。
 *   - 空态／错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import {
  defectList,
  defectStats,
  type DefectRow,
  type DefectStats,
} from '../defects/defects.api';

/** 严重度筛选（全部／P1／P2／P3） */
type SeverityFilter = 'ALL' | 'P1' | 'P2' | 'P3';

const SEVERITY_FILTERS: readonly { readonly key: SeverityFilter; readonly label: string }[] = [
  { key: 'ALL', label: '全部' },
  { key: 'P1', label: 'P1' },
  { key: 'P2', label: 'P2' },
  { key: 'P3', label: 'P3' },
];

export default function DefectsPage(): React.JSX.Element {
  const { token } = useAuth();
  const [rows, setRows] = useState<readonly DefectRow[]>([]);
  const [stats, setStats] = useState<DefectStats | null>(null);
  const [filter, setFilter] = useState<SeverityFilter>('ALL');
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
        const [list, stat] = await Promise.all([defectList(token), defectStats(token)]);
        if (cancelled) {
          return;
        }
        setRows(list.items);
        setStats(stat);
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

  const visible = filter === 'ALL' ? rows : rows.filter((r) => r.severity === filter);
  const totalVisible = visible.length;
  const statEntries = stats === null ? [] : Object.entries(stats);

  return (
    <main className="defects-page">
      <h1>缺陷列表</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : (
        <>
          <section className="defect-stats" aria-label="按严重度统计（可见项目口径）">
            {loading ? (
              <p className="loading">加载中…</p>
            ) : statEntries.length === 0 ? (
              <p className="empty">暂无统计数据</p>
            ) : (
              <ul>
                {statEntries.map(([severity, count]) => (
                  <li key={severity}>
                    <span className="severity">{severity}</span>
                    <span className="count">{count}</span>
                  </li>
                ))}
              </ul>
            )}
          </section>
          <section className="defect-list" aria-label="缺陷明细">
            <div className="filter-bar" role="group" aria-label="严重度筛选">
              {SEVERITY_FILTERS.map((f) => (
                <button
                  key={f.key}
                  type="button"
                  className={filter === f.key ? 'active' : ''}
                  onClick={() => setFilter(f.key)}
                >
                  {f.label}
                </button>
              ))}
            </div>
            {loading ? (
              <p className="loading">加载中…</p>
            ) : totalVisible === 0 ? (
              <p className="empty">暂无可见缺陷</p>
            ) : (
              <table>
                <thead>
                  <tr>
                    <th>编号</th>
                    <th>标题</th>
                    <th>严重度</th>
                    <th>状态</th>
                    <th>项目</th>
                  </tr>
                </thead>
                <tbody>
                  {visible.map((row) => (
                    <tr key={row.code}>
                      <td>{row.code}</td>
                      <td>{row.title}</td>
                      <td>{row.severity}</td>
                      <td>{row.status}</td>
                      <td>{row.projectCode ?? '—'}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </section>
        </>
      )}
    </main>
  );
}
