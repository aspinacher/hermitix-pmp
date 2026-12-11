/**
 * AutomationToDefectPage.tsx —— 「自动化转缺陷」页（FR-M21 / G132 CRUD 批次续）。
 *
 * 口径：
 *   - 转缺陷为后端写操作（automation:write 权限判定在后端，写入留痕）：前端不本地补偿。
 *   - 表单四字段（缺陷编号/规格编号/缺陷标题/项目码必填）；403/409 透出领域文案。
 *   - 成功态返回缺陷码与来源用例（来源用例由后端关联，前端只展示）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { automationToDefect, type AutomationToDefectResponse } from '../automationtodefect/automationtodefect.api';

export default function AutomationToDefectPage(): React.JSX.Element {
  const { token } = useAuth();
  const [defectCode, setDefectCode] = useState('');
  const [specCode, setSpecCode] = useState('');
  const [title, setTitle] = useState('');
  const [projectCode, setProjectCode] = useState('');
  const [result, setResult] = useState<AutomationToDefectResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || defectCode === '' || specCode === '' || title === '' || projectCode === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await automationToDefect(token, { defectCode, specCode, title, projectCode });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="automation-to-defect-page">
      <h1>自动化转缺陷</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="automation-to-defect-form" aria-label="自动化转缺陷">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            缺陷编号
            <input value={defectCode} onChange={(e) => setDefectCode(e.target.value)} required />
          </label>
          <label>
            规格编号
            <input value={specCode} onChange={(e) => setSpecCode(e.target.value)} required />
          </label>
          <label>
            缺陷标题
            <input value={title} onChange={(e) => setTitle(e.target.value)} required />
          </label>
          <label>
            项目码
            <input value={projectCode} onChange={(e) => setProjectCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            转缺陷
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已转缺陷 <strong>{result.code}</strong>（来源用例 {result.sourceCase}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
