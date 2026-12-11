/**
 * ReviewCreatePage.tsx —— 「评审创建」页（FR-M11 / G145 CRUD 批次续）。
 *
 * 口径：
 *   - 创建为后端写操作（review:write 权限判定在后端，关键状态变更）：前端不本地补偿。
 *   - 表单三字段（评审编号/目标编号/评审类型下拉）；403/409 透出领域文案。
 *   - kind 为 ReviewKind 枚举名（DESIGN/TECH/SECURITY——后端 valueOf 校验非法值 409）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { reviewCreate, type ReviewCreateResponse } from '../reviewcreate/reviewcreate.api';

export default function ReviewCreatePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [targetCode, setTargetCode] = useState('');
  const [kind, setKind] = useState('DESIGN');
  const [result, setResult] = useState<ReviewCreateResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || targetCode === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await reviewCreate(token, { code, targetCode, kind });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="review-create-page">
      <h1>评审创建</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="review-create-form" aria-label="评审创建">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            评审编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            目标编号
            <input value={targetCode} onChange={(e) => setTargetCode(e.target.value)} required />
          </label>
          <label>
            评审类型
            <select value={kind} onChange={(e) => setKind(e.target.value)}>
              <option value="DESIGN">DESIGN（设计评审）</option>
              <option value="TECH">TECH（技术评审）</option>
              <option value="SECURITY">SECURITY（安全评审）</option>
            </select>
          </label>
          <button type="submit" disabled={busy}>
            创建评审
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已创建评审 <strong>{result.code}</strong>（初始状态 {result.status}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
