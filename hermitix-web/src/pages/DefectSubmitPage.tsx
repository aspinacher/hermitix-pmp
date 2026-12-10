/**
 * DefectSubmitPage.tsx —— 「缺陷提交」页（FR-M11 / G98 CRUD 批次首例）。
 *
 * 口径：
 *   - 提交为后端写操作（defect:write 项目视图判定在后端）：前端不本地补偿。
 *   - 表单四字段（编号/标题/严重度/项目码——projectCode 必填）；403/409 透出领域文案
 *     （缺项目码→409 领域守卫；无权限→403 项目视图）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { defectSubmit, type DefectSubmitResponse } from '../defectsubmit/defectsubmit.api';

export default function DefectSubmitPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [title, setTitle] = useState('');
  const [severity, setSeverity] = useState('P2');
  const [projectCode, setProjectCode] = useState('');
  const [result, setResult] = useState<DefectSubmitResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || title === '' || projectCode === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await defectSubmit(token, { code, title, severity, projectCode });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="defect-submit-page">
      <h1>缺陷提交</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="defect-submit-form" aria-label="缺陷提交">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            缺陷编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            标题
            <input value={title} onChange={(e) => setTitle(e.target.value)} required />
          </label>
          <label>
            严重度
            <select value={severity} onChange={(e) => setSeverity(e.target.value)}>
              <option value="P1">P1</option>
              <option value="P2">P2</option>
              <option value="P3">P3</option>
            </select>
          </label>
          <label>
            项目码
            <input value={projectCode} onChange={(e) => setProjectCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            提交缺陷
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已提交：<strong>{result.code}</strong>（{result.severity} · 状态 {result.status}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
