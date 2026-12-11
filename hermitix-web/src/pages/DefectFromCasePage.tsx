/**
 * DefectFromCasePage.tsx —— 「用例转缺陷」页（FR-M13 / G153 CRUD 批次续）。
 *
 * 口径：
 *   - 转换为后端写操作（defect:write 权限判定在后端）：前端不本地补偿。
 *   - 表单五字段（缺陷码/来源用例/标题/项目码/严重度下拉）；403/409 透出领域文案。
 *   - 成功态返回后端 row 投影（severity/status 以后端返字段为准——前端禁本地编）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { defectFromCase, type DefectFromCaseResponse } from '../defectfromcase/defectfromcase.api';

export default function DefectFromCasePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [sourceCase, setSourceCase] = useState('');
  const [title, setTitle] = useState('');
  const [projectCode, setProjectCode] = useState('');
  const [severity, setSeverity] = useState('S2');
  const [result, setResult] = useState<DefectFromCaseResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || sourceCase === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await defectFromCase(token, { code, sourceCase, title, projectCode, severity });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="defect-from-case-page">
      <h1>用例转缺陷</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="defect-from-case-form" aria-label="用例转缺陷">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            缺陷码
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            来源用例
            <input value={sourceCase} onChange={(e) => setSourceCase(e.target.value)} required />
          </label>
          <label>
            标题
            <input value={title} onChange={(e) => setTitle(e.target.value)} />
          </label>
          <label>
            项目码
            <input value={projectCode} onChange={(e) => setProjectCode(e.target.value)} required />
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
          <button type="submit" disabled={busy}>
            转换为缺陷
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              用例 <strong>{sourceCase}</strong> 已转缺陷 <strong>{result.code}</strong>（严重度 {result.severity} · 状态 {result.status}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
