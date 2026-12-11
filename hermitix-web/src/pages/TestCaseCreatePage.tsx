/**
 * TestCaseCreatePage.tsx —— 「测试用例创建」页（FR-M10 / G139 CRUD 批次续）。
 *
 * 口径：
 *   - 创建为后端写操作（case:write 项目维度权限判定在后端）：前端不本地补偿。
 *   - 表单四字段（用例编号/标题/模块/项目码）；403/409 透出领域文案（无权限/重复）。
 *   - 成功态返回初始状态（后端状态机 label）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { testCaseCreate, type TestCaseCreateResponse } from '../testcasecreate/testcasecreate.api';

export default function TestCaseCreatePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [title, setTitle] = useState('');
  const [moduleName, setModuleName] = useState('');
  const [projectCode, setProjectCode] = useState('');
  const [result, setResult] = useState<TestCaseCreateResponse | null>(null);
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
      const data = await testCaseCreate(token, { code, title, module: moduleName, projectCode });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="testcase-create-page">
      <h1>测试用例创建</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="testcase-create-form" aria-label="测试用例创建">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            用例编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            标题
            <input value={title} onChange={(e) => setTitle(e.target.value)} required />
          </label>
          <label>
            模块
            <input value={moduleName} onChange={(e) => setModuleName(e.target.value)} />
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
              已创建用例 <strong>{result.code}</strong>（初始状态 {result.status}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
