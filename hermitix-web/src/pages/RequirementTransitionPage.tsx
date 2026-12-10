/**
 * RequirementTransitionPage.tsx —— 「需求状态迁移」页（FR-M12 / G118 CRUD 批次续）。
 *
 * 口径：
 *   - 迁移为后端写操作（requirement:write 权限判定在后端）：前端不本地补偿。
 *   - 表单两字段（需求编号/目标状态下拉）；403/409 透出领域文案（无权限/对象不存在/
 *     状态机拒绝/非法状态）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { requirementTransition, type RequirementTransitionResponse } from '../requirementtransition/requirementtransition.api';

export default function RequirementTransitionPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [target, setTarget] = useState('REVIEWING');
  const [result, setResult] = useState<RequirementTransitionResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await requirementTransition(token, code, { target });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="requirement-transition-page">
      <h1>需求状态迁移</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="requirement-transition-form" aria-label="需求状态迁移">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            需求编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            目标状态
            <select value={target} onChange={(e) => setTarget(e.target.value)}>
              <option value="DRAFT">DRAFT（草稿）</option>
              <option value="REVIEWING">REVIEWING（评审中）</option>
              <option value="APPROVED">APPROVED（已批准）</option>
              <option value="IMPLEMENTED">IMPLEMENTED（已实现）</option>
              <option value="REJECTED">REJECTED（已驳回）</option>
            </select>
          </label>
          <button type="submit" disabled={busy}>
            迁移状态
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              需求 <strong>{result.code}</strong> 当前状态：<strong>{result.status}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
