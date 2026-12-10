/**
 * KnowledgeItemPage.tsx —— 「知识条目创建」页（FR-M25 / G115 CRUD 批次续）。
 *
 * 口径：
 *   - 创建为后端写操作（knowledge:write 权限判定在后端）：前端不本地补偿。
 *   - 表单四字段（编号/标题/内容/来源关联——**来源必填**：FR-M25 禁无据经验，
 *     缺失由后端领域守卫 409 拒绝）。
 *   - 403/409 透出领域文案（无权限/对象不存在/重复/来源缺）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { knowledgeItemCreate, type KnowledgeItemCreateResponse } from '../knowledgeitem/knowledgeitem.api';

export default function KnowledgeItemPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [title, setTitle] = useState('');
  const [content, setContent] = useState('');
  const [sourceRef, setSourceRef] = useState('');
  const [result, setResult] = useState<KnowledgeItemCreateResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || title === '' || content === '' || sourceRef === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await knowledgeItemCreate(token, { code, title, content, sourceRef });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="knowledge-item-page">
      <h1>知识条目创建</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="knowledge-item-form" aria-label="知识条目创建">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            条目编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            条目标题
            <input value={title} onChange={(e) => setTitle(e.target.value)} required />
          </label>
          <label>
            条目内容
            <textarea value={content} onChange={(e) => setContent(e.target.value)} required rows={5} />
          </label>
          <label>
            来源关联（必填——禁无据经验）
            <input value={sourceRef} onChange={(e) => setSourceRef(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            创建条目
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已创建：<strong>{result.code}</strong>（来源 {result.sourceRef}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
