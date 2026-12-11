/**
 * DataPoolEntryPage.tsx —— 「数据池条目登记」页（FR-M12 / G164 CRUD 批次续）。
 *
 * 口径：
 *   - 登记为后端写操作（datafactory:write 权限判定在后端，FR-M12 造数）：前端不本地补偿。
 *   - 表单三字段（池码/条目键/条目值）；403/409 透出领域文案（无权限/重复）。
 *   - 成功态返回池码与条目键回显（后端关联）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { dataPoolEntryAdd, type DataPoolEntryResponse } from '../datapoolentry/datapoolentry.api';

export default function DataPoolEntryPage(): React.JSX.Element {
  const { token } = useAuth();
  const [pool, setPool] = useState('');
  const [key, setKey] = useState('');
  const [value, setValue] = useState('');
  const [result, setResult] = useState<DataPoolEntryResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || pool === '' || key === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await dataPoolEntryAdd(token, pool, { key, value });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="datapool-entry-page">
      <h1>数据池条目登记</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="datapool-entry-form" aria-label="数据池条目登记">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            池码
            <input value={pool} onChange={(e) => setPool(e.target.value)} required />
          </label>
          <label>
            条目键
            <input value={key} onChange={(e) => setKey(e.target.value)} required />
          </label>
          <label>
            条目值
            <input value={value} onChange={(e) => setValue(e.target.value)} />
          </label>
          <button type="submit" disabled={busy}>
            登记条目
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已在数据池 <strong>{result.pool}</strong> 登记条目 <strong>{result.key}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
