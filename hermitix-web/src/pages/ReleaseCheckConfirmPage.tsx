/**
 * ReleaseCheckConfirmPage.tsx —— 「发布检查项确认」页（FR-M15 / G176 CRUD 批次续）。
 *
 * 口径：
 *   - 确认为后端写操作（release:write 权限判定在后端，发布域按项目维度）：前端不本地补偿。
 *   - 表单四字段（发布单码/检查项码/确认状态下拉/确认人）；403/409 透出领域文案
 *     （无权限/对象不存在/非法状态——状态合法性由后端 valueOf 校验）。
 *   - status 为 CheckStatus 枚举名（PENDING/PASSED/FAILED）。
 *   - 成功态返回发布单与检查项回显。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { releaseCheckConfirm, type ReleaseCheckConfirmResponse } from '../releasecheckconfirm/releasecheckconfirm.api';

export default function ReleaseCheckConfirmPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [item, setItem] = useState('');
  const [status, setStatus] = useState('PASSED');
  const [confirmer, setConfirmer] = useState('');
  const [result, setResult] = useState<ReleaseCheckConfirmResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || item === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await releaseCheckConfirm(token, code, item, { status, confirmer });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="release-check-confirm-page">
      <h1>发布检查项确认</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="release-check-confirm-form" aria-label="发布检查项确认">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            发布单码
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            检查项码
            <input value={item} onChange={(e) => setItem(e.target.value)} required />
          </label>
          <label>
            确认状态
            <select value={status} onChange={(e) => setStatus(e.target.value)}>
              <option value="PENDING">PENDING（待确认）</option>
              <option value="PASSED">PASSED（通过）</option>
              <option value="FAILED">FAILED（未通过）</option>
            </select>
          </label>
          <label>
            确认人
            <input value={confirmer} onChange={(e) => setConfirmer(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            确认检查项
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              发布单 <strong>{result.releaseCode}</strong> 检查项 <strong>{result.item}</strong> 已确认
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
