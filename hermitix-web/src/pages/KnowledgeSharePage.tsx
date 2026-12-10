/**
 * KnowledgeSharePage.tsx —— 「知识分享创建」页（FR-M25 / G122 CRUD 批次续）。
 *
 * 口径：
 *   - 创建为后端写操作（**knowledge:share** 分享专项授权判定在后端）：前端不本地补偿。
 *   - 表单一字段（目标条目编号）；403/409 透出领域文案（无权限/对象不存在/重复）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { knowledgeShareCreate, type KnowledgeShareResponse } from '../knowledgeshare/knowledgeshare.api';

export default function KnowledgeSharePage(): React.JSX.Element {
  const { token } = useAuth();
  const [targetCode, setTargetCode] = useState('');
  const [result, setResult] = useState<KnowledgeShareResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || targetCode === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await knowledgeShareCreate(token, { targetCode });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="knowledge-share-page">
      <h1>知识分享创建</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="knowledge-share-form" aria-label="知识分享创建">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            目标条目编号
            <input value={targetCode} onChange={(e) => setTargetCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            创建分享
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              分享引用：<strong>{result.shareId}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
