/**
 * WorkHourLogPage.tsx —— 「迭代工时登记」页（FR-M08 / G125 CRUD 批次续）。
 *
 * 口径：
 *   - 登记为后端写操作（collab:write 权限判定在后端）：前端不本地补偿。
 *   - 表单四字段（迭代编号/记录标识/人员/小时数）；403/409 透出领域文案。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { workHourLog, type WorkHourLogResponse } from '../workhourlog/workhourlog.api';

export default function WorkHourLogPage(): React.JSX.Element {
  const { token } = useAuth();
  const [iterationCode, setIterationCode] = useState('');
  const [id, setId] = useState('');
  const [person, setPerson] = useState('');
  const [hours, setHours] = useState('1');
  const [result, setResult] = useState<WorkHourLogResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || iterationCode === '' || id === '' || person === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await workHourLog(token, iterationCode, {
        id,
        person,
        hours: Number.parseFloat(hours) || 1,
      });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="workhour-log-page">
      <h1>迭代工时登记</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="workhour-log-form" aria-label="迭代工时登记">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            迭代编号
            <input value={iterationCode} onChange={(e) => setIterationCode(e.target.value)} required />
          </label>
          <label>
            记录标识
            <input value={id} onChange={(e) => setId(e.target.value)} required />
          </label>
          <label>
            人员
            <input value={person} onChange={(e) => setPerson(e.target.value)} required />
          </label>
          <label>
            小时数
            <input value={hours} onChange={(e) => setHours(e.target.value)} />
          </label>
          <button type="submit" disabled={busy}>
            登记工时
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              迭代 <strong>{result.iteration}</strong> 已登记人员 <strong>{result.person}</strong> 工时
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
