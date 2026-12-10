/**
 * RequirementCreatePage.tsx —— 「需求创建」页（FR-M12 / G101 CRUD 批次续）。
 *
 * 口径：
 *   - 创建为后端写操作（requirement:write 权限判定在后端）：前端不本地补偿。
 *   - 表单四字段（编号/标题/层级/提出人）；403/409 透出领域文案（重复/无权限/非法层级）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { requirementCreate, type RequirementCreateResponse } from '../requirementcreate/requirementcreate.api';

export default function RequirementCreatePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [title, setTitle] = useState('');
  const [level, setLevel] = useState('L1');
  const [proposer, setProposer] = useState('');
  const [result, setResult] = useState<RequirementCreateResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || title === '' || proposer === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await requirementCreate(token, { code, title, level, proposer });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="requirement-create-page">
      <h1>需求创建</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="requirement-create-form" aria-label="需求创建">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            需求编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            需求标题
            <input value={title} onChange={(e) => setTitle(e.target.value)} required />
          </label>
          <label>
            需求层级
            <select value={level} onChange={(e) => setLevel(e.target.value)}>
              <option value="L0">L0</option>
              <option value="L1">L1</option>
              <option value="L2">L2</option>
            </select>
          </label>
          <label>
            提出人
            <input value={proposer} onChange={(e) => setProposer(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            创建需求
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已创建：<strong>{result.code}</strong>（初始状态 {result.status}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
