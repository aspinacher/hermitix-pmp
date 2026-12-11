/**
 * TestPlanCreatePage.tsx —— 「测试计划创建」页（FR-M09 / G154 CRUD 批次续）。
 *
 * 口径：
 *   - 创建为后端写操作（**plan:write 项目维度权限判定在后端——projectCode 参与**）：
 *     前端不本地补偿。
 *   - 表单三字段（计划码/名称/项目码）；403/409 透出领域文案（无权限/重复）。
 *   - 成功态返回初始状态标签（后端状态机 label）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { testPlanCreate, type TestPlanCreateResponse } from '../testplancreate/testplancreate.api';

export default function TestPlanCreatePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [projectCode, setProjectCode] = useState('');
  const [result, setResult] = useState<TestPlanCreateResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || name === '' || projectCode === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await testPlanCreate(token, { code, name, projectCode });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="testplan-create-page">
      <h1>测试计划创建</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="testplan-create-form" aria-label="测试计划创建">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            计划码
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            名称
            <input value={name} onChange={(e) => setName(e.target.value)} required />
          </label>
          <label>
            项目码
            <input value={projectCode} onChange={(e) => setProjectCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            创建计划
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已创建计划 <strong>{result.code}</strong>（初始状态 {result.status}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
