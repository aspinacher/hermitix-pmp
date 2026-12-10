/**
 * StakeholderRefPage.tsx —— 「干系人引用登记」页（FR-M06 / G120 CRUD 批次续）。
 *
 * 口径：
 *   - 登记为后端写操作（**charter:stakeholder** 干系人专项授权判定在后端）：前端不本地补偿。
 *   - 表单两字段（干系人标识/引用者）；403/409 透出领域文案（无权限/对象不存在）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { stakeholderReference, type StakeholderRefResponse } from '../stakeholderref/stakeholderref.api';

export default function StakeholderRefPage(): React.JSX.Element {
  const { token } = useAuth();
  const [id, setId] = useState('');
  const [referencer, setReferencer] = useState('');
  const [result, setResult] = useState<StakeholderRefResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || id === '' || referencer === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await stakeholderReference(token, id, { referencer });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="stakeholder-ref-page">
      <h1>干系人引用登记</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="stakeholder-ref-form" aria-label="干系人引用登记">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            干系人标识
            <input value={id} onChange={(e) => setId(e.target.value)} required />
          </label>
          <label>
            引用者
            <input value={referencer} onChange={(e) => setReferencer(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            登记引用
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              干系人 <strong>{result.id}</strong> 引用登记：{result.referenced ? '已登记' : '未登记'}
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
