/**
 * KnowledgeCreatePage.tsx —— 「知识文档创建」页（FR-M25 / G113 CRUD 批次续）。
 *
 * 口径：
 *   - 创建为后端写操作（knowledge:write 权限判定在后端）：前端不本地补偿。
 *   - 表单三字段（编号/标题/父文档——父文档可留空＝根文档）。
 *   - 403/409 透出领域文案（无权限/对象不存在/重复）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { knowledgeDocCreate, type KnowledgeDocCreateResponse } from '../knowledgecreate/knowledgecreate.api';

export default function KnowledgeCreatePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [title, setTitle] = useState('');
  const [parentCode, setParentCode] = useState('');
  const [result, setResult] = useState<KnowledgeDocCreateResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || title === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await knowledgeDocCreate(token, { code, title, parentCode });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="knowledge-create-page">
      <h1>知识文档创建</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="knowledge-create-form" aria-label="知识文档创建">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            文档编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            文档标题
            <input value={title} onChange={(e) => setTitle(e.target.value)} required />
          </label>
          <label>
            父文档编号（留空＝根文档）
            <input value={parentCode} onChange={(e) => setParentCode(e.target.value)} />
          </label>
          <button type="submit" disabled={busy}>
            创建文档
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已创建：<strong>{result.code}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
