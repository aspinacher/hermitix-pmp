/**
 * ChaosCreatePage.tsx —— 「混沌场景创建」页（FR-M20 / G105 CRUD 批次续）。
 *
 * 口径：
 *   - 创建为后端高危写操作（chaos:write 权限判定在后端）：前端不本地补偿。
 *   - 表单七字段（编号/名称/故障模板/稳态指标/假设/目标节点/中止条件）。
 *   - 403/409 透出领域文案（无权限/对象不存在/重复）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { chaosCreate, type ChaosCreateResponse } from '../chaoscreate/chaoscreate.api';

export default function ChaosCreatePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [faultTemplate, setFaultTemplate] = useState('');
  const [steadyStateMetric, setSteadyStateMetric] = useState('');
  const [hypothesis, setHypothesis] = useState('');
  const [targetNodes, setTargetNodes] = useState('');
  const [abortCondition, setAbortCondition] = useState('');
  const [result, setResult] = useState<ChaosCreateResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || name === '' || faultTemplate === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const nodes = targetNodes === '' ? [] : targetNodes.split(',').map((n) => n.trim()).filter((n) => n !== '');
      const data = await chaosCreate(token, {
        code,
        name,
        faultTemplate,
        steadyStateMetric,
        hypothesis,
        targetNodes: nodes,
        abortCondition,
      });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="chaos-create-page">
      <h1>混沌场景创建</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="chaos-create-form" aria-label="混沌场景创建">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            场景编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            场景名称
            <input value={name} onChange={(e) => setName(e.target.value)} required />
          </label>
          <label>
            故障模板
            <input value={faultTemplate} onChange={(e) => setFaultTemplate(e.target.value)} required />
          </label>
          <label>
            稳态指标
            <input value={steadyStateMetric} onChange={(e) => setSteadyStateMetric(e.target.value)} />
          </label>
          <label>
            稳态假设
            <input value={hypothesis} onChange={(e) => setHypothesis(e.target.value)} />
          </label>
          <label>
            目标节点（逗号分隔）
            <input value={targetNodes} onChange={(e) => setTargetNodes(e.target.value)} />
          </label>
          <label>
            中止条件
            <input value={abortCondition} onChange={(e) => setAbortCondition(e.target.value)} />
          </label>
          <button type="submit" disabled={busy}>
            创建场景
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已创建：<strong>{result.code}</strong>（故障模板 {result.template}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
