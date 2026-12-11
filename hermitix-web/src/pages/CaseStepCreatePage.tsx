/**
 * CaseStepCreatePage.tsx —— 「用例版本创建」页（FR-M10 / G140 CRUD 批次续）。
 *
 * 口径：
 *   - 创建为后端写操作（case:write 权限判定在后端）：前端不本地补偿。
 *   - **动态步骤行表单**（添加/删除步骤，序号按行序自动分配）；403/409 透出领域文案。
 *   - version 由后端分配序号——成功态展示后端版本号（前端禁本地生成版本号猜测）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { caseStepCreate, type CaseStep, type CaseStepCreateResponse } from '../casestepcreate/casestepcreate.api';

const EMPTY_STEP = { action: '', expected: '' } as const;

export default function CaseStepCreatePage(): React.JSX.Element {
  const { token } = useAuth();
  const [caseCode, setCaseCode] = useState('');
  const [note, setNote] = useState('');
  const [author, setAuthor] = useState('');
  const [steps, setSteps] = useState<readonly { action: string; expected: string }[]>([EMPTY_STEP]);
  const [result, setResult] = useState<CaseStepCreateResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  function updateStep(index: number, patch: Partial<{ action: string; expected: string }>): void {
    setSteps((prev) => prev.map((row, i) => (i === index ? { ...row, ...patch } : row)));
  }

  function addStep(): void {
    setSteps((prev) => [...prev, EMPTY_STEP]);
  }

  function removeStep(index: number): void {
    setSteps((prev) => (prev.length <= 1 ? prev : prev.filter((_, i) => i !== index)));
  }

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || caseCode === '') {
      return;
    }
    const validSteps: CaseStep[] = steps
      .filter((row) => row.action !== '' && row.expected !== '')
      .map((row, i) => ({ seq: i + 1, action: row.action, expected: row.expected }));
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await caseStepCreate(token, caseCode, {
        note,
        author,
        steps: validSteps.length === 0 ? null : validSteps,
      });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="casestep-create-page">
      <h1>用例版本创建</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="casestep-create-form" aria-label="用例版本创建">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            用例编号
            <input value={caseCode} onChange={(e) => setCaseCode(e.target.value)} required />
          </label>
          <label>
            版本备注
            <input value={note} onChange={(e) => setNote(e.target.value)} required />
          </label>
          <label>
            作者
            <input value={author} onChange={(e) => setAuthor(e.target.value)} required />
          </label>
          <table>
            <thead>
              <tr>
                <th>序号</th>
                <th>操作</th>
                <th>预期</th>
                <th>动作</th>
              </tr>
            </thead>
            <tbody>
              {steps.map((row, index) => (
                <tr key={index}>
                  <td>{index + 1}</td>
                  <td>
                    <input value={row.action} onChange={(e) => updateStep(index, { action: e.target.value })} />
                  </td>
                  <td>
                    <input value={row.expected} onChange={(e) => updateStep(index, { expected: e.target.value })} />
                  </td>
                  <td>
                    <button type="button" disabled={steps.length <= 1} onClick={() => removeStep(index)}>
                      删除
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          <div className="casestep-create-actions">
            <button type="button" onClick={addStep}>
              添加步骤
            </button>
            <button type="submit" disabled={busy}>
              创建版本
            </button>
          </div>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              用例 <strong>{result.case_}</strong> 已创建版本 v<strong>{result.version}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
