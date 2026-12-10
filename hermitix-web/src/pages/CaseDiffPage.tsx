/**
 * CaseDiffPage.tsx —— 「用例版本差异」页（FR-M10 版本对比 / G83 前端切片）。
 *
 * 口径：
 *   - 差异为后端计算结果（case:read 权限判定在后端）：前端不本地补偿。
 *   - 查询表单：用例编号＋起止版本号→新增/删除步骤数差异卡。
 *   - 409（对象或版本不存在）透出领域文案。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { caseDiff, type CaseDiffResponse } from '../casediff/casediff.api';

export default function CaseDiffPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [result, setResult] = useState<CaseDiffResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onQuery(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || from === '' || to === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await caseDiff(token, code, Number(from), Number(to));
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="case-diff-page">
      <h1>用例版本差异</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="case-diff-query" aria-label="版本差异查询">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            用例编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            起始版本
            <input type="number" value={from} onChange={(e) => setFrom(e.target.value)} required />
          </label>
          <label>
            目标版本
            <input type="number" value={to} onChange={(e) => setTo(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            查询差异
          </button>
        </form>
        {result !== null ? (
          <ul className="count-cards">
            <li className="count-card">
              <span className="count-label">新增步骤</span>
              <span className="count-value">{String(result.added)}</span>
            </li>
            <li className="count-card">
              <span className="count-label">删除步骤</span>
              <span className="count-value">{String(result.removed)}</span>
            </li>
          </ul>
        ) : null}
      </section>
    </main>
  );
}
