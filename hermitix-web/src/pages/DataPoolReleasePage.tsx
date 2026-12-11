/**
 * DataPoolReleasePage.tsx —— 「数据取用释放」页（FR-M12 / G166 CRUD 批次续）。
 *
 * 口径：
 *   - 释放为后端写操作（datafactory:write 权限判定在后端，关键状态变更）：前端不本地补偿。
 *   - 表单纯字段（取用标识）——端点无请求体（契约真源）。
 *   - 403/409 透出领域文案（无权限/对象不存在——状态机拒绝由后端判定，前端不本地编合法释放）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { dataPoolRelease, type DataPoolReleaseResponse } from '../datapoolrelease/datapoolrelease.api';

export default function DataPoolReleasePage(): React.JSX.Element {
  const { token } = useAuth();
  const [id, setId] = useState('');
  const [result, setResult] = useState<DataPoolReleaseResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || id === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await dataPoolRelease(token, id);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="datapool-release-page">
      <h1>数据取用释放</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="datapool-release-form" aria-label="数据取用释放">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            取用标识
            <input value={id} onChange={(e) => setId(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            释放取用
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              取用 <strong>{result.id}</strong> 当前状态：{result.released ? '已释放' : '未释放'}
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
