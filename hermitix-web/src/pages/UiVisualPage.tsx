/**
 * UiVisualPage.tsx —— 「UI 视觉基线比对」页（FR-M19 / G135 CRUD 批次续）。
 *
 * 口径：
 *   - 比对为后端写操作（uitest:write 权限判定在后端）：前端不本地补偿。
 *   - 表单三字段（用例编号/断点标识/基线校验和）；403/409 透出领域文案（无权限/基线不存在）。
 *   - **result 比对结果由后端判定——前端只展示禁本地编造**。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { uiVisualCompare, type UiVisualResponse } from '../uivisual/uivisual.api';

export default function UiVisualPage(): React.JSX.Element {
  const { token } = useAuth();
  const [caseCode, setCaseCode] = useState('');
  const [breakpoint, setBreakpoint] = useState('');
  const [checksum, setChecksum] = useState('');
  const [result, setResult] = useState<UiVisualResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || caseCode === '' || breakpoint === '' || checksum === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await uiVisualCompare(token, caseCode, { breakpoint, checksum });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="ui-visual-page">
      <h1>UI 视觉基线比对</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="ui-visual-form" aria-label="UI 视觉基线比对">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            用例编号
            <input value={caseCode} onChange={(e) => setCaseCode(e.target.value)} required />
          </label>
          <label>
            断点标识
            <input value={breakpoint} onChange={(e) => setBreakpoint(e.target.value)} required />
          </label>
          <label>
            基线校验和
            <input value={checksum} onChange={(e) => setChecksum(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            执行比对
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              用例 <strong>{result.case_}</strong> 断点 <strong>{result.breakpoint}</strong> 比对结果：
              <strong>{result.result}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
