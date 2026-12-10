/**
 * RiskRegisterPage.tsx —— 「风险登记」页（FR-M26 / G104 CRUD 批次续）。
 *
 * 口径：
 *   - 登记为后端写操作（身份认证必填；领域守卫 409 兜底）：前端不本地补偿。
 *   - 表单四字段（编号/标题/等级下拉/项目码——项目码可留空＝全局风险）。
 *   - 409 透出领域文案（对象不存在/重复）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { riskRegister, type RiskRegisterResponse } from '../riskregister/riskregister.api';

export default function RiskRegisterPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [title, setTitle] = useState('');
  const [level, setLevel] = useState('高');
  const [projectCode, setProjectCode] = useState('');
  const [result, setResult] = useState<RiskRegisterResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || title === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await riskRegister(token, { code, title, level, projectCode });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="risk-register-page">
      <h1>风险登记</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="risk-register-form" aria-label="风险登记">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            风险编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            风险标题
            <input value={title} onChange={(e) => setTitle(e.target.value)} required />
          </label>
          <label>
            等级
            <select value={level} onChange={(e) => setLevel(e.target.value)}>
              <option value="高">高</option>
              <option value="中">中</option>
              <option value="低">低</option>
            </select>
          </label>
          <label>
            项目码（留空＝全局风险）
            <input value={projectCode} onChange={(e) => setProjectCode(e.target.value)} />
          </label>
          <button type="submit" disabled={busy}>
            登记风险
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已登记：<strong>{result.code}</strong>（初始状态 {result.state}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
