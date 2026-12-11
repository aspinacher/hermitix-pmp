/**
 * CaseDeletePage.tsx —— 「测试用例删除」页（FR-M10 / G142 CRUD 批次续）。
 *
 * 口径：
 *   - 删除为后端写操作（case:write 权限判定在后端）：前端不本地补偿。
 *   - 表单一字段（用例编号）；204 无响应体＝成功；403/409 透出领域文案。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { caseDelete } from '../casedelete/casedelete.api';

export default function CaseDeletePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [done, setDone] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setDone(false);
    try {
      await caseDelete(token, code);
      setDone(true);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="case-delete-page">
      <h1>测试用例删除</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="case-delete-form" aria-label="测试用例删除">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            用例编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            删除用例
          </button>
        </form>
        {done ? (
          <div className="submit-result">
            <p>
              用例 <strong>{code}</strong> 已删除
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
