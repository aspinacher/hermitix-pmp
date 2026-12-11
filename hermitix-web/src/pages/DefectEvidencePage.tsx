/**
 * DefectEvidencePage.tsx —— 「缺陷证据上传」页（FR-M13 / G152 CRUD 批次续）。
 *
 * 口径：
 *   - 上传为后端写操作（defect:write 权限判定在后端）：前端不本地补偿。
 *   - 表单四字段（缺陷码/证据标识/文件名/内容引用）；403/409 透出领域文案。
 *   - 成功态返回证据标识与所属缺陷码（后端关联）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { defectEvidenceAttach, type DefectEvidenceResponse } from '../defectevidence/defectevidence.api';

export default function DefectEvidencePage(): React.JSX.Element {
  const { token } = useAuth();
  const [defectCode, setDefectCode] = useState('');
  const [id, setId] = useState('');
  const [fileName, setFileName] = useState('');
  const [contentRef, setContentRef] = useState('');
  const [result, setResult] = useState<DefectEvidenceResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || defectCode === '' || id === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await defectEvidenceAttach(token, defectCode, { id, fileName, contentRef });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="defect-evidence-page">
      <h1>缺陷证据上传</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="defect-evidence-form" aria-label="缺陷证据上传">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            缺陷码
            <input value={defectCode} onChange={(e) => setDefectCode(e.target.value)} required />
          </label>
          <label>
            证据标识
            <input value={id} onChange={(e) => setId(e.target.value)} required />
          </label>
          <label>
            文件名
            <input value={fileName} onChange={(e) => setFileName(e.target.value)} required />
          </label>
          <label>
            内容引用
            <input value={contentRef} onChange={(e) => setContentRef(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            上传证据
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              证据 <strong>{result.id}</strong> 已关联缺陷 <strong>{result.defect}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
