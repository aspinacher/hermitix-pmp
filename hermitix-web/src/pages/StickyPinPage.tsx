/**
 * StickyPinPage.tsx —— 「看板便签置顶切换」页（FR-M08 / G127 CRUD 批次续）。
 *
 * 口径：
 *   - 置顶切换为后端写操作（collab:write 权限判定在后端）：前端不本地补偿。
 *   - **togglePin 语义**：每次调用翻转置顶状态（不是设置），返回翻转后布尔。
 *   - 表单一字段（便签标识）；403/409 透出领域文案（无权限/对象不存在）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { stickyPinToggle, type StickyPinResponse } from '../stickypin/stickypin.api';

export default function StickyPinPage(): React.JSX.Element {
  const { token } = useAuth();
  const [stickyId, setStickyId] = useState('');
  const [result, setResult] = useState<StickyPinResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || stickyId === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await stickyPinToggle(token, stickyId);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="sticky-pin-page">
      <h1>看板便签置顶切换</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="sticky-pin-form" aria-label="看板便签置顶切换">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            便签标识
            <input value={stickyId} onChange={(e) => setStickyId(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            切换置顶
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              便签 <strong>{result.id}</strong> 置顶状态：<strong>{result.pinned ? '已置顶' : '未置顶'}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
