/**
 * StickyCreatePage.tsx —— 「看板便签创建」页（FR-M08 / G126 CRUD 批次续）。
 *
 * 口径：
 *   - 创建为后端写操作（collab:write 权限判定在后端）：前端不本地补偿。
 *   - 表单三字段（迭代编号/便签标识可空/内容——标识留空＝后端 nanoTime 兜底）。
 *   - 403/409 透出领域文案（无权限/对象不存在/重复）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { stickyCreate, type StickyCreateResponse } from '../stickynote/stickynote.api';

export default function StickyCreatePage(): React.JSX.Element {
  const { token } = useAuth();
  const [iterationCode, setIterationCode] = useState('');
  const [stickyId, setStickyId] = useState('');
  const [content, setContent] = useState('');
  const [result, setResult] = useState<StickyCreateResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || iterationCode === '' || content === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await stickyCreate(token, iterationCode, {
        id: stickyId === '' ? null : stickyId,
        content,
      });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="sticky-create-page">
      <h1>看板便签创建</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="sticky-create-form" aria-label="看板便签创建">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            迭代编号
            <input value={iterationCode} onChange={(e) => setIterationCode(e.target.value)} required />
          </label>
          <label>
            便签标识（留空＝自动生成）
            <input value={stickyId} onChange={(e) => setStickyId(e.target.value)} />
          </label>
          <label>
            便签内容
            <textarea value={content} onChange={(e) => setContent(e.target.value)} required rows={4} />
          </label>
          <button type="submit" disabled={busy}>
            创建便签
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已创建便签 <strong>{result.id}</strong>（置顶 {result.pinned ? '是' : '否'}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
