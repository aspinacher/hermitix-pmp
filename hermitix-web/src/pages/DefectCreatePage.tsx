/**
 * DefectCreatePage.tsx —— 「缺陷提交」页（FR-M13 / G149 CRUD 批次续）。
 *
 * 口径：
 *   - 提交为后端写操作（**defect:write 项目维度权限判定在后端——projectCode 参与**）：
 *     前端不本地补偿。
 *   - 表单四字段（缺陷码/标题/严重度下拉/项目码）；403/409 透出领域文案。
 *   - 成功态返回后端 row 投影（severity/status 等以后端返字段为准——前端禁本地编）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { defectCreate, type DefectCreateResponse } from '../defectcreate/defectcreate.api';

export default function DefectCreatePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [title, setTitle] = useState('');
  const [severity, setSeverity] = useState('S2');
  const [projectCode, setProjectCode] = useState('');
  const [result, setResult] = useState<DefectCreateResponse | null>(null);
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
      const data = await defectCreate(token, { code, title, severity, projectCode });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="defect-create-page">
      <h1>缺陷提交</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="defect-create-form" aria-label="缺陷提交">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            缺陷码
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            标题
            <input value={title} onChange={(e) => setTitle(e.target.value)} required />
          </label>
          <label>
            严重度
            <select value={severity} onChange={(e) => setSeverity(e.target.value)}>
              <option value="S1">S1（致命）</option>
              <option value="S2">S2（严重）</option>
              <option value="S3">S3（一般）</option>
              <option value="S4">S4（轻微）</option>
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
              已提交缺陷 <strong>{result.code}</strong>（严重度 {result.severity} · 状态 {result.status}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
