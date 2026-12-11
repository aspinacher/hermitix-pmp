/**
 * DataPoolClaimPage.tsx —— 「数据取用登记」页（FR-M12 / G165 CRUD 批次续）。
 *
 * 口径：
 *   - 取用为后端写操作（datafactory:write 权限判定在后端，FR-M12 造数）：前端不本地补偿。
 *   - 表单三字段（池码/条目键/取用人）；取用人可省略——后端以当前登录用户兜底。
 *   - 403/409 透出领域文案（无权限/对象不存在/已取用——占用判定由后端负责）。
 *   - 成功态返回取用标识与释放布尔（后端状态）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { dataPoolClaim, type DataPoolClaimResponse } from '../datapoolclaim/datapoolclaim.api';

export default function DataPoolClaimPage(): React.JSX.Element {
  const { token } = useAuth();
  const [pool, setPool] = useState('');
  const [key, setKey] = useState('');
  const [claimant, setClaimant] = useState('');
  const [result, setResult] = useState<DataPoolClaimResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || pool === '' || key === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await dataPoolClaim(token, pool, key, { claimant });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="datapool-claim-page">
      <h1>数据取用登记</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="datapool-claim-form" aria-label="数据取用登记">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            池码
            <input value={pool} onChange={(e) => setPool(e.target.value)} required />
          </label>
          <label>
            条目键
            <input value={key} onChange={(e) => setKey(e.target.value)} required />
          </label>
          <label>
            取用人（可省略，后端按当前用户兜底）
            <input value={claimant} onChange={(e) => setClaimant(e.target.value)} />
          </label>
          <button type="submit" disabled={busy}>
            登记取用
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已登记取用 <strong>{result.id}</strong>（{result.released ? '已释放' : '未释放'}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
