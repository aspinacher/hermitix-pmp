/**
 * UiTestRunCreatePage.tsx —— 「UI 测试执行登记」页（FR-M19 / G133 CRUD 批次续）。
 *
 * 口径：
 *   - 登记为后端写操作（uitest:write 权限判定在后端，写入留痕）：前端不本地补偿。
 *   - 表单四字段（用例编号/执行标识/驱动器/断言详情＋判定下拉）；403/409 透出领域文案。
 *   - 成功态返回 caseVersion（后端服务端判定的快照版本——前端不本地编版本）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { uiRunCreate, type UiRunCreateResponse } from '../uitestrun/uitestrun.api';

export default function UiTestRunCreatePage(): React.JSX.Element {
  const { token } = useAuth();
  const [caseCode, setCaseCode] = useState('');
  const [id, setId] = useState('');
  const [driver, setDriver] = useState('chrome');
  const [verdict, setVerdict] = useState('PASS');
  const [assertionDetail, setAssertionDetail] = useState('');
  const [result, setResult] = useState<UiRunCreateResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || caseCode === '' || id === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await uiRunCreate(token, caseCode, { id, driver, verdict, assertionDetail });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="ui-test-run-create-page">
      <h1>UI 测试执行登记</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="ui-test-run-create-form" aria-label="UI 测试执行登记">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            用例编号
            <input value={caseCode} onChange={(e) => setCaseCode(e.target.value)} required />
          </label>
          <label>
            执行标识
            <input value={id} onChange={(e) => setId(e.target.value)} required />
          </label>
          <label>
            驱动器
            <select value={driver} onChange={(e) => setDriver(e.target.value)}>
              <option value="chrome">chrome</option>
              <option value="firefox">firefox</option>
              <option value="edge">edge</option>
            </select>
          </label>
          <label>
            判定
            <select value={verdict} onChange={(e) => setVerdict(e.target.value)}>
              <option value="PASS">PASS</option>
              <option value="FAIL">FAIL</option>
            </select>
          </label>
          <label>
            断言详情
            <textarea
              value={assertionDetail}
              onChange={(e) => setAssertionDetail(e.target.value)}
              rows={4}
            />
          </label>
          <button type="submit" disabled={busy}>
            登记执行
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已登记执行 <strong>{result.id}</strong>（用例版本 v{result.caseVersion} · 判定 {result.verdict}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
