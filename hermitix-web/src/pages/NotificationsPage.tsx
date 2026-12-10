/**
 * NotificationsPage.tsx —— 「我的通知」页（FR-M13 / G63 前端切片）。
 *
 * 口径：
 *   - 通知个人域：按当前登录用户名（useAuth().username）作为 recipient 查询——
 *     前端不查别人的收件箱（发送与已读回执需 write 权限，本页只读）。
 *   - 空列表＝正常业务态（200 空数组），禁误报「数据未初始化」。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { notificationList, type NotificationRow } from '../notifications/notifications.api';

export default function NotificationsPage(): React.JSX.Element {
  const { token, username } = useAuth();
  const [rows, setRows] = useState<readonly NotificationRow[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    async function load(): Promise<void> {
      if (token === null || username === null) {
        return;
      }
      setLoading(true);
      setError(null);
      try {
        const list = await notificationList(token, username);
        if (cancelled) {
          return;
        }
        setRows(list.items);
      } catch (err) {
        if (cancelled) {
          return;
        }
        setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
      } finally {
        if (!cancelled) {
          setLoading(false);
        }
      }
    }
    void load();
    return () => {
      cancelled = true;
    };
  }, [token, username]);

  return (
    <main className="notifications-page">
      <h1>我的通知</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : (
        <section className="notification-list" aria-label="通知明细">
          {loading ? (
            <p className="loading">加载中…</p>
          ) : rows.length === 0 ? (
            <p className="empty">暂无通知</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>编号</th>
                  <th>事件引用</th>
                  <th>渠道</th>
                  <th>已读</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.id}>
                    <td>{row.id}</td>
                    <td>{row.eventRef}</td>
                    <td>{row.channel}</td>
                    <td>{row.read ? '已读' : '未读'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </section>
      )}
    </main>
  );
}
