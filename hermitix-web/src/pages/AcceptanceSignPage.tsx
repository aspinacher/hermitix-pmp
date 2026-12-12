/**
 * AcceptanceSignPage.tsx —— 「验收签署」页（FR-M15 / G179 CRUD 批次续）。
 *
 * 口径：
 *   - 签署为后端写操作（release:write 权限判定在后端，发布域按项目维度）：前端不本地补偿。
 *   - 表单四字段（验收单码/需求码/签署判定下拉/签署人）；403/409 透出领域文案
 *     （无权限/对象不存在/非法判定——判定合法性由后端 valueOf 校验）。
 *   - verdict 为 SignVerdict 枚举名（PENDING/ACCEPTED/RETURNED）。
 *   - 成功态返回验收单与需求两端回显。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { acceptanceSign, type AcceptanceSignResponse } from '../acceptancesign/acceptancesign.api';

export default function AcceptanceSignPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [requirementCode, setRequirementCode] = useState('');
  const [verdict, setVerdict] = useState('ACCEPTED');
  const [signer, setSigner] = useState('');
  const [result, setResult] = useState<AcceptanceSignResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || requirementCode === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await acceptanceSign(token, code, { requirementCode, verdict, signer });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="acceptance-sign-page">
      <h1>验收签署</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="acceptance-sign-form" aria-label="验收签署">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            验收单码
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            需求码
            <input value={requirementCode} onChange={(e) => setRequirementCode(e.target.value)} required />
          </label>
          <label>
            签署判定
            <select value={verdict} onChange={(e) => setVerdict(e.target.value)}>
              <option value="PENDING">PENDING（待定）</option>
              <option value="ACCEPTED">ACCEPTED（接受）</option>
              <option value="RETURNED">RETURNED（退回）</option>
            </select>
          </label>
          <label>
            签署人
            <input value={signer} onChange={(e) => setSigner(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            签署验收
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              验收单 <strong>{result.acceptance}</strong> 需求 <strong>{result.requirement}</strong> 已签署
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
