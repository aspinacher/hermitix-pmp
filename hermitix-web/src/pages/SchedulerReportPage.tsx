/**
 * SchedulerReportPage.tsx —— 「调度执行上报」页（FR-M14 / G170 CRUD 批次续）。
 *
 * 口径：
 *   - 上报为后端写操作（scheduler:write 权限判定在后端，执行平权原则）：前端不本地补偿。
 *   - 表单五字段（任务标识/节点标识/进度序号/执行状态/明细）；403/409 透出领域文案
 *     （无权限/对象不存在/非法状态——状态合法性由后端判定）。
 *   - 成功态返回后端接受的上报回显（seq 与 state 以后端返字段为准）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { schedulerReport, type SchedulerReportResponse } from '../schedulerreport/schedulerreport.api';

export default function SchedulerReportPage(): React.JSX.Element {
  const { token } = useAuth();
  const [taskId, setTaskId] = useState('');
  const [nodeId, setNodeId] = useState('');
  const [seq, setSeq] = useState('1');
  const [state, setState] = useState('RUNNING');
  const [detail, setDetail] = useState('');
  const [result, setResult] = useState<SchedulerReportResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || taskId === '' || nodeId === '') {
      return;
    }
    const seqNumber = Number.parseInt(seq, 10);
    if (Number.isNaN(seqNumber)) {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await schedulerReport(token, { taskId, nodeId, seq: seqNumber, state, detail });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="scheduler-report-page">
      <h1>调度执行上报</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="scheduler-report-form" aria-label="调度执行上报">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            任务标识
            <input value={taskId} onChange={(e) => setTaskId(e.target.value)} required />
          </label>
          <label>
            节点标识
            <input value={nodeId} onChange={(e) => setNodeId(e.target.value)} required />
          </label>
          <label>
            进度序号
            <input
              type="number"
              value={seq}
              onChange={(e) => setSeq(e.target.value)}
              min={1}
              required
            />
          </label>
          <label>
            执行状态
            <input value={state} onChange={(e) => setState(e.target.value)} required />
          </label>
          <label>
            明细
            <textarea
              value={detail}
              onChange={(e) => setDetail(e.target.value)}
              rows={4}
            />
          </label>
          <button type="submit" disabled={busy}>
            上报进度
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              任务 <strong>{result.taskId}</strong> 进度 {result.seq} 已接受（状态 {result.state}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
