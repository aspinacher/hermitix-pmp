/**
 * SchedulerSamplePage.tsx —— 「调度样例登记」页（FR-M14 / G172 CRUD 批次续）。
 *
 * 口径：
 *   - 登记为后端写操作（scheduler:write 权限判定在后端，执行平权原则）：前端不本地补偿。
 *   - 表单纯字段（任务标识）——**参数走查询串（契约真源 @RequestParam），前端禁臆造请求体**。
 *   - 403/409 透出领域文案（无权限/对象不存在——样例落存由后端负责）。
 *   - 成功态返回任务标识与落存布尔（persisted 恒 true——后端受理即落存）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { schedulerSamplePersist, type SchedulerSampleResponse } from '../schedulersample/schedulersample.api';

export default function SchedulerSamplePage(): React.JSX.Element {
  const { token } = useAuth();
  const [taskId, setTaskId] = useState('');
  const [result, setResult] = useState<SchedulerSampleResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || taskId === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await schedulerSamplePersist(token, taskId);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="scheduler-sample-page">
      <h1>调度样例登记</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="scheduler-sample-form" aria-label="调度样例登记">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            任务标识
            <input value={taskId} onChange={(e) => setTaskId(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            登记样例
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              任务 <strong>{result.taskId}</strong> 执行样例{result.persisted ? '已落存' : '未落存'}
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
