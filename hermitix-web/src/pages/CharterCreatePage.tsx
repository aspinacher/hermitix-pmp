/**
 * CharterCreatePage.tsx —— 「立项单创建」页（FR-M06 / G100 CRUD 批次续）。
 *
 * 口径：
 *   - 创建为后端写操作（charter:write 权限判定在后端）：前端不本地补偿。
 *   - 表单两字段（编号/名称）；403/409 透出领域文案（重复/无权限）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { charterCreate, type CharterCreateResponse } from '../chartercreate/chartercreate.api';

export default function CharterCreatePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [result, setResult] = useState<CharterCreateResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || name === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await charterCreate(token, { code, name });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="charter-create-page">
      <h1>立项单创建</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="charter-create-form" aria-label="立项单创建">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            立项单编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            立项单名称
            <input value={name} onChange={(e) => setName(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            创建立项单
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
