/**
 * RisksPage.tsx —— 「风险清单」页（FR-M26 / G94 前端切片）。
 *
 * 口径：
 *   - 列表为后端条目裁剪结果（FR-M27）：前端不做二次过滤、不做计数补偿。
 *   - 空列表＝正常业务态（200 空数组，禁误报「数据未初始化」）。
 *   - projectCode null＝全局对象（显示「全局」）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { riskList, type RiskRow } from '../risks/risks.api';

export default function RisksPage(): React.JSX.Element {
  const { token } = useAuth();
  const [rows, setRows] = useState<readonly RiskRow[]>([]);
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
        const list = await riskList(token);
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
    <main className="risks-page">
      <h1>风险清单</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : (
        <section className="risk-list" aria-label="风险明细">
          {loading ? (
            <p className="loading">加载中…</p>
          ) : rows.length === 0 ? (
            <p className="empty">暂无可见风险</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>编号</th>
                  <th>标题</th>
                  <th>等级</th>
                  <th>状态</th>
                  <th>项目</th>
                  <th>负责人</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.code}>
                    <td>{row.code}</td>
                    <td>{row.title}</td>
                    <td>{row.level}</td>
                    <td>{row.state}</td>
                    <td>{row.projectCode ?? '全局'}</td>
                    <td>{row.owner}</td>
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
