/**
 * SchedulerHeartbeatPage.tsx —— 「调度心跳」页（FR-M14 / G168 CRUD 批次续）。
 *
 * 口径：
 *   - 心跳为后端写操作（scheduler:write 权限判定在后端，执行平权原则）：前端不本地补偿。
 *   - 表单纯字段（节点标识）——端点无请求体（契约真源，禁臆造请求体）。
 *   - 403/409 透出领域文案（无权限/对象不存在——节点须先注册）。
 *   - 成功态返回节点标识与就绪状态（心跳即就绪信号，后端状态机判定）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { schedulerHeartbeat, type SchedulerHeartbeatResponse } from '../schedulerheartbeat/schedulerheartbeat.api';

export default function SchedulerHeartbeatPage(): React.JSX.Element {
  const { token } = useAuth();
  const [nodeId, setNodeId] = useState('');
  const [result, setResult] = useState<SchedulerHeartbeatResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || nodeId === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await schedulerHeartbeat(token, nodeId);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="scheduler-heartbeat-page">
      <h1>调度心跳</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="scheduler-heartbeat-form" aria-label="调度心跳">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            节点标识
            <input value={nodeId} onChange={(e) => setNodeId(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            上报心跳
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              节点 <strong>{result.nodeId}</strong> 当前状态：{result.ready ? '已就绪' : '未就绪'}
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
