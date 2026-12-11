/**
 * IterationCreatePage.tsx —— 「迭代创建」页（FR-M08 / G129 CRUD 批次续）。
 *
 * 口径：
 *   - 创建为后端写操作（collab:write 权限判定在后端）：前端不本地补偿。
 *   - 表单两字段（迭代编号/迭代名称）；403/409 透出领域文案（无权限/重复）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 *
 * 布局口径（用户三要求）：内容区单列居中 `width: min(960px, calc(100% - 32px))`＋
 * 工具栏仅表单区块（远低于视口 1/5）；按钮为常规桌面高度量级，不占大部分空间。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { iterationCreate, type IterationCreateResponse } from '../iterationcreate/iterationcreate.api';

export default function IterationCreatePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [result, setResult] = useState<IterationCreateResponse | null>(null);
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
      const data = await iterationCreate(token, { code, name });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="iteration-create-page">
      <h1>迭代创建</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="iteration-create-form" aria-label="迭代创建">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            迭代编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            迭代名称
            <input value={name} onChange={(e) => setName(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            创建迭代
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已创建：<strong>{result.code}</strong>（初始阶段 {result.stage}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
