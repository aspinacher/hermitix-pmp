/**
 * StubRuleAddPage.tsx —— 「挡板规则热加载」页（FR-M16 / G108 CRUD 批次续）。
 *
 * 口径：
 *   - 热加载为后端运行态变更（stub:write 权限判定在后端，均留痕）：前端不本地补偿。
 *   - 表单五字段（挡板编号/规则编号/交易类型/匹配条件/响应模板——单条规则提交，
 *     后端按整组替换语义处理）。
 *   - 403/409 透出领域文案（无权限/挡板不存在）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { stubRuleHotLoad } from '../stubruleadd/stubruleadd.api';

export default function StubRuleAddPage(): React.JSX.Element {
  const { token } = useAuth();
  const [stubCode, setStubCode] = useState('');
  const [ruleId, setRuleId] = useState('');
  const [txType, setTxType] = useState('');
  const [matchCondition, setMatchCondition] = useState('');
  const [responseTemplate, setResponseTemplate] = useState('');
  const [done, setDone] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || stubCode === '' || ruleId === '' || txType === '' || matchCondition === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setDone(false);
    try {
      await stubRuleHotLoad(token, stubCode, [
        { id: ruleId, txType, matchCondition, responseTemplate },
      ]);
      setDone(true);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="stub-rule-add-page">
      <h1>挡板规则热加载</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="stub-rule-add-form" aria-label="挡板规则热加载">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            挡板编号
            <input value={stubCode} onChange={(e) => setStubCode(e.target.value)} required />
          </label>
          <label>
            规则编号
            <input value={ruleId} onChange={(e) => setRuleId(e.target.value)} required />
          </label>
          <label>
            交易类型
            <input value={txType} onChange={(e) => setTxType(e.target.value)} required />
          </label>
          <label>
            匹配条件
            <input value={matchCondition} onChange={(e) => setMatchCondition(e.target.value)} required />
          </label>
          <label>
            响应模板
            <input value={responseTemplate} onChange={(e) => setResponseTemplate(e.target.value)} />
          </label>
          <button type="submit" disabled={busy}>
            热加载规则
          </button>
        </form>
        {done ? (
          <div className="submit-result">
            <p>
              已热加载：<strong>{ruleId || '—'}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
