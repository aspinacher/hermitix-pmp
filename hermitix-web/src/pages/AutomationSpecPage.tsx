/**
 * AutomationSpecPage.tsx —— 「自动化规格保存」页（FR-M21 / G109 CRUD 批次续）。
 *
 * 口径：
 *   - 保存为后端写操作（automation:write 项目视图判定在后端，写入留痕）：前端不本地补偿。
 *   - 表单四字段（编号/框架/脚本/项目码——同码保存＝升版，返回新版本号）。
 *   - 403/409 透出领域文案（无权限/对象不存在/重复）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { automationSpecSave, type AutomationSpecResponse } from '../automationspec/automationspec.api';

export default function AutomationSpecPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [framework, setFramework] = useState('Playwright');
  const [script, setScript] = useState('');
  const [projectCode, setProjectCode] = useState('');
  const [result, setResult] = useState<AutomationSpecResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || script === '' || projectCode === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await automationSpecSave(token, { code, framework, script, projectCode });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="automation-spec-page">
      <h1>自动化规格保存</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="automation-spec-form" aria-label="自动化规格保存">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            规格编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            框架
            <select value={framework} onChange={(e) => setFramework(e.target.value)}>
              <option value="Playwright">Playwright</option>
              <option value="Selenium">Selenium</option>
              <option value="Cypress">Cypress</option>
            </select>
          </label>
          <label>
            脚本内容
            <textarea value={script} onChange={(e) => setScript(e.target.value)} required rows={6} />
          </label>
          <label>
            项目码
            <input value={projectCode} onChange={(e) => setProjectCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            保存规格
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已保存：<strong>{result.code}</strong>（新版本 v{result.version}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
