/**
 * CaseCreatePage.tsx —— 「用例创建」页（FR-M10 / G103 CRUD 批次续）。
 *
 * 口径：
 *   - 创建为后端写操作（case:write 项目视图判定在后端）：前端不本地补偿。
 *   - 表单四字段（编号/标题/模块/项目码——projectCode 必填）；403/409 透出领域文案。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { caseCreate, type CaseCreateResponse } from '../casecreate/casecreate.api';

export default function CaseCreatePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [title, setTitle] = useState('');
  const [module, setModule] = useState('');
  const [projectCode, setProjectCode] = useState('');
  const [result, setResult] = useState<CaseCreateResponse | null>(null);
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
      const data = await caseCreate(token, { code, title, module, projectCode });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="case-create-page">
      <h1>用例创建</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="case-create-form" aria-label="用例创建">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            用例编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            用例标题
            <input value={title} onChange={(e) => setTitle(e.target.value)} required />
          </label>
          <label>
            所属模块
            <input value={module} onChange={(e) => setModule(e.target.value)} required />
          </label>
          <label>
            项目码
            <input value={projectCode} onChange={(e) => setProjectCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            创建用例
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已创建：<strong>{result.code}</strong>（初始状态 {result.status}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
