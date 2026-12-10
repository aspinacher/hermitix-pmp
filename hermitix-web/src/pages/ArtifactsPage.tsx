/**
 * ArtifactsPage.tsx —— 「制品清单」页（FR-M14 / G59 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（artifact:read 权限判定在后端）：前端不本地补偿。
 *   - 空列表＝正常业务态（200 空数组），禁误报「数据未初始化」。
 *   - 下载令牌签发为独立授权（artifact:token）——本页仅展示清单，不触发下载。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { artifactList, type ArtifactRow } from '../artifacts/artifact.api';

export default function ArtifactsPage(): React.JSX.Element {
  const { token } = useAuth();
  const [rows, setRows] = useState<readonly ArtifactRow[]>([]);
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
        const list = await artifactList(token);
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
    <main className="artifacts-page">
      <h1>制品清单</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : (
        <section className="artifact-list" aria-label="制品明细">
          {loading ? (
            <p className="loading">加载中…</p>
          ) : rows.length === 0 ? (
            <p className="empty">暂无制品</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>编号</th>
                  <th>名称</th>
                  <th>类型</th>
                  <th>大小（字节）</th>
                  <th>校验和</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.code}>
                    <td>{row.code}</td>
                    <td>{row.name}</td>
                    <td>{row.type}</td>
                    <td>{String(row.sizeBytes)}</td>
                    <td>{row.checksum}</td>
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
