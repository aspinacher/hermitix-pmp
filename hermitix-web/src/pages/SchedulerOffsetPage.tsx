/**
 * SchedulerOffsetPage.tsx —— 「调度偏移提交」页（FR-M14 / G171 CRUD 批次续）。
 *
 * 口径：
 *   - 提交为后端写操作（scheduler:write 权限判定在后端，执行平权原则）：前端不本地补偿。
 *   - 表单两字段（任务标识/偏移值）——**参数走查询串（契约真源 @RequestParam），前端禁臆造请求体**。
 *   - 403/409 透出领域文案（无权限/对象不存在——偏移合法性由后端确认）。
 *   - 成功态返回后端确认的已提交偏移（非前端提交值——以后端返字段为准）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { schedulerOffsetCommit, type SchedulerOffsetResponse } from '../scheduleroffset/scheduleroffset.api';

export default function SchedulerOffsetPage(): React.JSX.Element {
  const { token } = useAuth();
  const [taskId, setTaskId] = useState('');
  const [offset, setOffset] = useState('0');
  const [result, setResult] = useState<SchedulerOffsetResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || taskId === '') {
      return;
    }
    const offsetNumber = Number.parseInt(offset, 10);
    if (Number.isNaN(offsetNumber)) {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await schedulerOffsetCommit(token, taskId, offsetNumber);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="scheduler-offset-page">
      <h1>调度偏移提交</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="scheduler-offset-form" aria-label="调度偏移提交">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            任务标识
            <input value={taskId} onChange={(e) => setTaskId(e.target.value)} required />
          </label>
          <label>
            偏移值
            <input
              type="number"
              value={offset}
              onChange={(e) => setOffset(e.target.value)}
              min={0}
              required
            />
          </label>
          <button type="submit" disabled={busy}>
            提交偏移
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              任务 <strong>{result.taskId}</strong> 已提交偏移：<strong>{result.offset}</strong>（后端确认值）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
