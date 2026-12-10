/**
 * PolicyDefinePage.tsx —— 「访问策略定义」页（FR-M04 / G106 CRUD 批次续）。
 *
 * 口径：
 *   - 定义为后端写操作（accesspolicy:write 权限判定在后端）：前端不本地补偿。
 *   - 表单八字段（编号/资源前缀/时间窗起止/IP 前缀/限速/豁免角色/效果下拉）。
 *   - effect 合法值由后端校验（ALLOW/DENY/THROTTLE）；403/409 透出领域文案。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { policyDefine, type PolicyDefineResponse } from '../policydefine/policydefine.api';

export default function PolicyDefinePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [resourcePrefix, setResourcePrefix] = useState('');
  const [timeWindowStart, setTimeWindowStart] = useState('');
  const [timeWindowEnd, setTimeWindowEnd] = useState('');
  const [ipPrefix, setIpPrefix] = useState('');
  const [rateLimit, setRateLimit] = useState('0');
  const [excludedRole, setExcludedRole] = useState('');
  const [effect, setEffect] = useState('ALLOW');
  const [result, setResult] = useState<PolicyDefineResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || resourcePrefix === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await policyDefine(token, {
        code,
        resourcePrefix,
        timeWindowStart,
        timeWindowEnd,
        ipPrefix,
        rateLimit: Number.parseInt(rateLimit, 10) || 0,
        excludedRole,
        effect,
      });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="policy-define-page">
      <h1>访问策略定义</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="policy-define-form" aria-label="访问策略定义">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            策略编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            资源前缀
            <input value={resourcePrefix} onChange={(e) => setResourcePrefix(e.target.value)} required />
          </label>
          <label>
            时间窗开始（HH:mm）
            <input value={timeWindowStart} onChange={(e) => setTimeWindowStart(e.target.value)} />
          </label>
          <label>
            时间窗结束（HH:mm）
            <input value={timeWindowEnd} onChange={(e) => setTimeWindowEnd(e.target.value)} />
          </label>
          <label>
            IP 前缀
            <input value={ipPrefix} onChange={(e) => setIpPrefix(e.target.value)} />
          </label>
          <label>
            限速（次/分钟，0＝不限）
            <input value={rateLimit} onChange={(e) => setRateLimit(e.target.value)} />
          </label>
          <label>
            豁免角色
            <input value={excludedRole} onChange={(e) => setExcludedRole(e.target.value)} />
          </label>
          <label>
            效果
            <select value={effect} onChange={(e) => setEffect(e.target.value)}>
              <option value="ALLOW">ALLOW</option>
              <option value="DENY">DENY</option>
              <option value="THROTTLE">THROTTLE</option>
            </select>
          </label>
          <button type="submit" disabled={busy}>
            定义策略
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已定义：<strong>{result.code}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
