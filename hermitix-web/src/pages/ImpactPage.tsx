/**
 * ImpactPage.tsx —— 「需求影响分析」页（FR-M20 影响分析 / G86 前端切片）。
 *
 * 口径：
 *   - 结果为后端返回（trace:read 权限判定在后端）：前端不本地补偿。
 *   - 查询表单：输入需求编号→受影响对象清单。
 *   - 空数组＝无影响正常业务态（禁误报「数据未初始化」）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { requirementImpact, type ImpactResponse } from '../impact/impact.api';

export default function ImpactPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [result, setResult] = useState<ImpactResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onQuery(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await requirementImpact(token, code);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="impact-page">
      <h1>需求影响分析</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="impact-query" aria-label="需求影响分析">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            需求编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            查询影响面
          </button>
        </form>
        {result !== null ? (
          result.impacted.length === 0 ? (
            <p className="empty">无受影响对象（该需求无下游引用）</p>
          ) : (
            <div className="impact-result">
              <p className="impact-requirement">
                需求 <strong>{result.requirement}</strong> 的受影响对象（{result.impacted.length} 项）：
              </p>
              <ul>
                {result.impacted.map((item) => (
                  <li key={item}>{item}</li>
                ))}
              </ul>
            </div>
          )
        ) : null}
      </section>
    </main>
  );
}
