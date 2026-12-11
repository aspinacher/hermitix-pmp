/**
 * SchedulerNodePage.tsx —— 「调度节点注册」页（FR-M14 / G167 CRUD 批次续）。
 *
 * 口径：
 *   - 注册为后端写操作（scheduler:write 权限判定在后端，执行平权原则）：前端不本地补偿。
 *   - 表单两字段（节点标识/节点地址）；403/409 透出领域文案（无权限/对象不存在）。
 *   - 成功态返回节点标识与就绪布尔（注册即未就绪——就绪由心跳推进，前端禁本地置真）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { schedulerNodeRegister, type SchedulerNodeResponse } from '../schedulernode/schedulernode.api';

export default function SchedulerNodePage(): React.JSX.Element {
  const { token } = useAuth();
  const [nodeId, setNodeId] = useState('');
  const [address, setAddress] = useState('');
  const [result, setResult] = useState<SchedulerNodeResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || nodeId === '' || address === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await schedulerNodeRegister(token, { nodeId, address });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="scheduler-node-page">
      <h1>调度节点注册</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="scheduler-node-form" aria-label="调度节点注册">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            节点标识
            <input value={nodeId} onChange={(e) => setNodeId(e.target.value)} required />
          </label>
          <label>
            节点地址
            <input value={address} onChange={(e) => setAddress(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            注册节点
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已注册节点 <strong>{result.nodeId}</strong>（{result.ready ? '已就绪' : '未就绪——就绪由心跳推进'}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
