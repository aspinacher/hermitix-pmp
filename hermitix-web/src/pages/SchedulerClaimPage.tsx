/**
 * SchedulerClaimPage.tsx —— 「调度任务取用」页（FR-M14 / G169 CRUD 批次续）。
 *
 * 口径：
 *   - 取用为后端写操作（scheduler:write 权限判定在后端，执行平权原则）：前端不本地补偿。
 *   - 表单两字段（节点标识/任务标识）；403/409 透出领域文案（无权限/对象不存在/任务不可取——
 *     任务可取性由后端状态机判定，前端不本地判）。
 *   - 成功态返回节点与任务标识（后端实际派发任务）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { schedulerClaim, type SchedulerClaimResponse } from '../schedulerclaim/schedulerclaim.api';

export default function SchedulerClaimPage(): React.JSX.Element {
  const { token } = useAuth();
  const [nodeId, setNodeId] = useState('');
  const [taskId, setTaskId] = useState('');
  const [result, setResult] = useState<SchedulerClaimResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || nodeId === '' || taskId === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await schedulerClaim(token, { nodeId, taskId });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="scheduler-claim-page">
      <h1>调度任务取用</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="scheduler-claim-form" aria-label="调度任务取用">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            节点标识
            <input value={nodeId} onChange={(e) => setNodeId(e.target.value)} required />
          </label>
          <label>
            任务标识
            <input value={taskId} onChange={(e) => setTaskId(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            取用任务
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              节点 <strong>{result.nodeId}</strong> 已取用任务 <strong>{result.taskId}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
