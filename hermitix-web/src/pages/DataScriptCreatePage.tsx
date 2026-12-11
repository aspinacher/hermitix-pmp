/**
 * DataScriptCreatePage.tsx —— 「数据脚本创建」页（FR-M12 / G163 CRUD 批次续）。
 *
 * 口径：
 *   - 创建为后端写操作（datafactory:write 权限判定在后端，FR-M12 造数）：前端不本地补偿。
 *   - 表单三字段（脚本码/名称/造数 DSL 多行）；403/409 透出领域文案（无权限/重复）。
 *   - 成功态返回脚本码回显。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { dataScriptCreate, type DataScriptCreateResponse } from '../datascriptcreate/datascriptcreate.api';

export default function DataScriptCreatePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [dsl, setDsl] = useState('');
  const [result, setResult] = useState<DataScriptCreateResponse | null>(null);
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
      const data = await dataScriptCreate(token, { code, name, dsl });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="datascript-create-page">
      <h1>数据脚本创建</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="datascript-create-form" aria-label="数据脚本创建">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            脚本码
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            名称
            <input value={name} onChange={(e) => setName(e.target.value)} required />
          </label>
          <label>
            造数 DSL
            <textarea
              value={dsl}
              onChange={(e) => setDsl(e.target.value)}
              rows={8}
              placeholder="route:users copy:3 fields:(id,name)"
              required
            />
          </label>
          <button type="submit" disabled={busy}>
            创建脚本
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已创建数据脚本 <strong>{result.code}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
