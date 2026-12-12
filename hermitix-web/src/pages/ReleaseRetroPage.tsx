/**
 * ReleaseRetroPage.tsx —— 「复盘挂接」页（FR-M15 / G184 CRUD 批次续）。
 *
 * 口径：
 *   - 挂接为后端写操作（release:write 权限判定在后端，发布域按项目维度）：前端不本地补偿。
 *   - 表单两字段（发布单码/复盘码）。
 *   - 403/409 透出领域文案（无权限/对象不存在——复盘存在性由后端判定，前端不本地校验）。
 *   - 成功态返回发布单与复盘两端回显。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { releaseRetroLink, type ReleaseRetroResponse } from '../releaseretro/releaseretro.api';

export default function ReleaseRetroPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [retroCode, setRetroCode] = useState('');
  const [result, setResult] = useState<ReleaseRetroResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || retroCode === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await releaseRetroLink(token, code, { retroCode });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="release-retro-page">
      <h1>复盘挂接</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="release-retro-form" aria-label="复盘挂接">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            发布单码
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            复盘码
            <input value={retroCode} onChange={(e) => setRetroCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            挂接复盘
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              发布单 <strong>{result.release}</strong> 已挂接复盘 <strong>{result.retro}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
