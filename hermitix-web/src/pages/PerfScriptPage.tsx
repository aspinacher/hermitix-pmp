/**
 * PerfScriptPage.tsx —— 「性能脚本保存」页（FR-M15 / G110 CRUD 批次续）。
 *
 * 口径：
 *   - 保存为后端写操作（performance:write 权限判定在后端，演练留痕）：前端不本地补偿。
 *   - 表单四字段（编号/名称/DSL 多行/校验布尔——valid 由用户勾选确认提交）。
 *   - 403/409 透出领域文案（无权限/重复/校验失败）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { perfScriptSave, type PerfScriptResponse } from '../perfscript/perfscript.api';

export default function PerfScriptPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [dsl, setDsl] = useState('');
  const [valid, setValid] = useState(true);
  const [result, setResult] = useState<PerfScriptResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || name === '' || dsl === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await perfScriptSave(token, { code, name, dsl, valid });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="perf-script-page">
      <h1>性能脚本保存</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="perf-script-form" aria-label="性能脚本保存">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            脚本编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            脚本名称
            <input value={name} onChange={(e) => setName(e.target.value)} required />
          </label>
          <label>
            DSL 内容
            <textarea value={dsl} onChange={(e) => setDsl(e.target.value)} required rows={6} />
          </label>
          <label>
            <input type="checkbox" checked={valid} onChange={(e) => setValid(e.target.checked)} />
            DSL 校验通过（由提交者确认）
          </label>
          <button type="submit" disabled={busy}>
            保存脚本
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已保存：<strong>{result.code}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
