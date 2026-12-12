/**
 * AcceptanceOpenPage.tsx —— 「验收单开启」页（FR-M15 / G178 CRUD 批次续）。
 *
 * 口径：
 *   - 开启为后端写操作（release:write 权限判定在后端，发布域按项目维度）：前端不本地补偿。
 *   - 表单三字段（验收单码/发布单码/需求码多行清单——提交前分割过滤空行）。
 *   - 403/409 透出领域文案（无权限/对象不存在/重复——验收可开启性由后端判定）。
 *   - 成功态返回验收单码回显。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { acceptanceOpen, type AcceptanceOpenResponse } from '../acceptanceopen/acceptanceopen.api';

export default function AcceptanceOpenPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [releaseCode, setReleaseCode] = useState('');
  const [requirementCodes, setRequirementCodes] = useState('');
  const [result, setResult] = useState<AcceptanceOpenResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || releaseCode === '') {
      return;
    }
    const reqCodes = requirementCodes
      .split(/[\n,;]/)
      .map((line) => line.trim())
      .filter((line) => line.length > 0);
    if (reqCodes.length === 0) {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await acceptanceOpen(token, { code, releaseCode, requirementCodes: reqCodes });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="acceptance-open-page">
      <h1>验收单开启</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="acceptance-open-form" aria-label="验收单开启">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            验收单码
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            发布单码
            <input value={releaseCode} onChange={(e) => setReleaseCode(e.target.value)} required />
          </label>
          <label>
            需求码清单（每行一个，或以逗号分隔）
            <textarea
              value={requirementCodes}
              onChange={(e) => setRequirementCodes(e.target.value)}
              rows={6}
              placeholder={"REQ-1\nREQ-2\nREQ-3"}
              required
            />
          </label>
          <button type="submit" disabled={busy}>
            开启验收单
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已开启验收单 <strong>{result.code}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
