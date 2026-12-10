/**
 * StakeholderRemovePage.tsx —— 「干系人移除」页（FR-M06 / G123 CRUD 批次续）。
 *
 * 口径：
 *   - 移除为后端写操作（charter:write 权限判定在后端）：前端不本地补偿。
 *   - 表单一字段（干系人标识）；204 无响应体＝成功；403/409 透出领域文案。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { stakeholderRemove } from '../stakeholderremove/stakeholderremove.api';

export default function StakeholderRemovePage(): React.JSX.Element {
  const { token } = useAuth();
  const [id, setId] = useState('');
  const [done, setDone] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || id === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setDone(false);
    try {
      await stakeholderRemove(token, id);
      setDone(true);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="stakeholder-remove-page">
      <h1>干系人移除</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="stakeholder-remove-form" aria-label="干系人移除">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            干系人标识
            <input value={id} onChange={(e) => setId(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            移除干系人
          </button>
        </form>
        {done ? (
          <div className="submit-result">
            <p>
              干系人 <strong>{id}</strong> 已移除
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
