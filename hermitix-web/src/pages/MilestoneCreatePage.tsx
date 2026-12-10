/**
 * MilestoneCreatePage.tsx —— 「里程碑创建」页（FR-M06 / G102 CRUD 批次续）。
 *
 * 口径：
 *   - 创建为后端写操作（charter:write 权限判定在后端）：前端不本地补偿。
 *   - 表单五字段（立项单编号/里程碑编号/名称/金额/截止日期 ISO）；403/409 透出领域文案
 *     （立项单不存在/重复/金额格式非法/日期格式非法）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { milestoneCreate, type MilestoneCreateResponse } from '../milestonecreate/milestonecreate.api';

export default function MilestoneCreatePage(): React.JSX.Element {
  const { token } = useAuth();
  const [charterCode, setCharterCode] = useState('');
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [amount, setAmount] = useState('');
  const [dueDate, setDueDate] = useState('');
  const [result, setResult] = useState<MilestoneCreateResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || charterCode === '' || code === '' || name === '' || amount === '' || dueDate === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await milestoneCreate(token, charterCode, { code, name, amount, dueDate });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="milestone-create-page">
      <h1>里程碑创建</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="milestone-create-form" aria-label="里程碑创建">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            立项单编号
            <input value={charterCode} onChange={(e) => setCharterCode(e.target.value)} required />
          </label>
          <label>
            里程碑编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            里程碑名称
            <input value={name} onChange={(e) => setName(e.target.value)} required />
          </label>
          <label>
            金额
            <input value={amount} onChange={(e) => setAmount(e.target.value)} required />
          </label>
          <label>
            截止日期（ISO-8601，如 2026-12-31T00:00:00Z）
            <input value={dueDate} onChange={(e) => setDueDate(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            创建里程碑
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已创建：<strong>{result.code}</strong>（金额 {result.amount}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
