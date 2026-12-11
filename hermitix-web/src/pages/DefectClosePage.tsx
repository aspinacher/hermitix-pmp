/**
 * DefectClosePage.tsx —— 「缺陷关闭」页（FR-M13 / G151 CRUD 批次续）。
 *
 * 口径：
 *   - 关闭为后端写操作（defect:write 权限判定在后端，关键状态变更）：前端不本地补偿。
 *   - 表单两字段（缺陷码/验证说明多行）；403/409 透出领域文案（无权限/状态机拒绝——
 *     后端状态机判定前端不本地编合法关闭）。
 *   - 成功态返回后端 row 投影（status 以后端返字段为准）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { defectClose, type DefectCloseResponse } from '../defectclose/defectclose.api';

export default function DefectClosePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [verifyNote, setVerifyNote] = useState('');
  const [result, setResult] = useState<DefectCloseResponse | null>(null);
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
      const data = await defectClose(token, code, { verifyNote });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="defect-close-page">
      <h1>缺陷关闭</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="defect-close-form" aria-label="缺陷关闭">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            缺陷码
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            验证说明
            <textarea
              value={verifyNote}
              onChange={(e) => setVerifyNote(e.target.value)}
              rows={4}
            />
          </label>
          <button type="submit" disabled={busy}>
            关闭缺陷
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              缺陷 <strong>{result.code}</strong> 已关闭（当前状态 {result.status}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
