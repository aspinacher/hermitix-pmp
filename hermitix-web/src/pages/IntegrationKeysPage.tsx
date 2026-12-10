/**
 * IntegrationKeysPage.tsx —— 「集成密钥清单」页（FR-M29 开放集成 / G97 前端切片）。
 *
 * 口径：
 *   - 列表为后端返回结果（openintegration:read 权限判定在后端）：前端不本地补偿。
 *   - **安全口径**：secretHash 为敏感哈希禁透出（后端投影已裁剪）。
 *   - 409 空态语义保留（清单空＝数据未初始化）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { integrationKeys, type IntegrationKeyRow } from '../integrationkeys/integrationkeys.api';

export default function IntegrationKeysPage(): React.JSX.Element {
  const { token } = useAuth();
  const [rows, setRows] = useState<readonly IntegrationKeyRow[]>([]);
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
        const data = await integrationKeys(token);
        if (cancelled) {
          return;
        }
        setRows(data.items);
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
    <main className="integration-keys-page">
      <h1>集成密钥清单</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : (
        <section className="integration-key-list" aria-label="密钥明细">
          {loading ? (
            <p className="loading">加载中…</p>
          ) : rows.length === 0 ? (
            <p className="empty">暂无密钥</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>密钥标识</th>
                  <th>持有人</th>
                  <th>状态</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.keyId}>
                    <td>{row.keyId}</td>
                    <td>{row.holder}</td>
                    <td>{row.revoked ? '已吊销' : '有效'}</td>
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
