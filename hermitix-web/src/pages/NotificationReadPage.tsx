/**
 * NotificationReadPage.tsx —— 「通知已读回执」页（FR-M14 / G185 CRUD 批次续）。
 *
 * 口径：
 *   - 已读回执为后端写操作（notification:write 权限判定在后端，通知个人域）：前端不本地补偿。
 *   - 表单纯字段（通知标识）——端点无请求体（契约真源）。
 *   - 403/409 透出领域文案（无权限/对象不存在——已读状态由后端状态机推进）。
 *   - 成功态返回通知标识与已读布尔（后端状态机推进，前端不本地置真）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { notificationMarkRead, type NotificationReadResponse } from '../notificationread/notificationread.api';

export default function NotificationReadPage(): React.JSX.Element {
  const { token } = useAuth();
  const [id, setId] = useState('');
  const [result, setResult] = useState<NotificationReadResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || id === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await notificationMarkRead(token, id);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="notification-read-page">
      <h1>通知已读回执</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="notification-read-form" aria-label="通知已读回执">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            通知标识
            <input value={id} onChange={(e) => setId(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            标记已读
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              通知 <strong>{result.id}</strong> 当前状态：{result.read ? '已读' : '未读'}
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
