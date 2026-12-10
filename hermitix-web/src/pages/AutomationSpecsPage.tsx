/**
 * AutomationSpecsPage.tsx —— 「自动化规格」页（FR-M21 / G50 前端切片）。
 *
 * 口径：
 *   - 登记表单：code/framework/script/projectCode 四字段（projectCode 必填——
 *     缺失时后端 409 领域守卫拒绝，前端透出领域文案，禁本地编造错误）。
 *   - 版本反查：按 code 查最新版（append-only 语义由后端真源）。
 *   - 空态/错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { saveSpec, specVersion, type SpecSaveResponse } from '../automation/automation.api';

export default function AutomationSpecsPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [framework, setFramework] = useState('junit');
  const [script, setScript] = useState('');
  const [projectCode, setProjectCode] = useState('');
  const [result, setResult] = useState<SpecSaveResponse | null>(null);
  const [queryCode, setQueryCode] = useState('');
  const [queryResult, setQueryResult] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || projectCode === '') {
      return;
    }
    setBusy(true);
    setError(null);
    try {
      const saved = await saveSpec(token, code, framework, script, projectCode);
      setResult(saved);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  async function onQuery(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || queryCode === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setQueryResult(null);
    try {
      const spec = await specVersion(token, queryCode);
      setQueryResult(`v${spec.version} · ${spec.framework}`);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="automation-specs-page">
      <h1>自动化规格登记</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="spec-form" aria-label="登记脚本规格">
        <h2>登记脚本规格</h2>
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            框架
            <input value={framework} onChange={(e) => setFramework(e.target.value)} required />
          </label>
          <label>
            脚本内容
            <input value={script} onChange={(e) => setScript(e.target.value)} required />
          </label>
          <label>
            项目码
            <input value={projectCode} onChange={(e) => setProjectCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            登记规格
          </button>
        </form>
        {result !== null ? (
          <p className="spec-result">
            已登记：<strong>{result.code}</strong> v{result.version}
          </p>
        ) : null}
      </section>
      <section className="spec-query" aria-label="版本反查">
        <h2>版本反查</h2>
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            规格编号
            <input value={queryCode} onChange={(e) => setQueryCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            反查最新版
          </button>
        </form>
        {queryResult !== null ? <p className="spec-result">{queryResult}</p> : null}
      </section>
    </main>
  );
}
