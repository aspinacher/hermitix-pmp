/**
 * CasesPage.tsx —— 「用例列表」页（FR-M10 / G48 前端切片）。
 *
 * 口径：
 *   - 列表为后端读裁剪结果（FR-M19＋FR-M27）：前端不做二次过滤、
 *     不对 403 做本地补偿（禁自行过滤与计数补偿）。
 *   - 空态（409 数据未初始化）与错误态 fail-closed 显式呈现（禁留白屏）。
 *   - 状态着色按后端 label（草稿/激活/归档语义由后端真源）。
 */

import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { caseList, type CaseRow } from '../cases/cases.api';

export default function CasesPage(): React.JSX.Element {
  const { token } = useAuth();
  const [rows, setRows] = useState<readonly CaseRow[]>([]);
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
        const list = await caseList(token);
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
    <main className="cases-page">
      <h1>用例列表</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : (
        <section className="case-list" aria-label="用例明细">
          {loading ? (
            <p className="loading">加载中…</p>
          ) : rows.length === 0 ? (
            <p className="empty">暂无可见用例</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>编号</th>
                  <th>标题</th>
                  <th>模块</th>
                  <th>项目</th>
                  <th>当前版本</th>
                  <th>状态</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.code}>
                    <td>{row.code}</td>
                    <td>{row.title}</td>
                    <td>{row.module}</td>
                    <td>{row.projectCode ?? '—'}</td>
                    <td>v{row.currentVersion}</td>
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
