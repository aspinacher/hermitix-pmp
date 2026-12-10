/**
 * CharterAttachPage.tsx —— 「立项单关联需求」页（FR-M06 / G124 CRUD 批次续）。
 *
 * 口径：
 *   - 关联为后端写操作（charter:write 权限判定在后端）：前端不本地补偿。
 *   - 表单两字段（立项单编号/需求编号）；403/409 透出领域文案（无权限/对象不存在/重复）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { charterAttach, type CharterAttachResponse } from '../charterattach/charterattach.api';

export default function CharterAttachPage(): React.JSX.Element {
  const { token } = useAuth();
  const [charterCode, setCharterCode] = useState('');
  const [requirementCode, setRequirementCode] = useState('');
  const [result, setResult] = useState<CharterAttachResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || charterCode === '' || requirementCode === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await charterAttach(token, charterCode, requirementCode);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="charter-attach-page">
      <h1>立项单关联需求</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="charter-attach-form" aria-label="立项单关联需求">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            立项单编号
            <input value={charterCode} onChange={(e) => setCharterCode(e.target.value)} required />
          </label>
          <label>
            需求编号
            <input value={requirementCode} onChange={(e) => setRequirementCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            关联需求
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              立项单 <strong>{result.charter}</strong> 已关联需求 <strong>{result.requirement}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
