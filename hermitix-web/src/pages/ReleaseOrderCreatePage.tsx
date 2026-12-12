/**
 * ReleaseOrderCreatePage.tsx —— 「发布单创建」页（FR-M15 / G174 CRUD 批次续）。
 *
 * 口径：
 *   - 创建为后端写操作（**release:write 项目维度权限判定在后端——projectCode 参与**）：
 *     前端不本地补偿。
 *   - 表单四字段（发布单码/版本/环境/项目码）；403/409 透出领域文案（无权限/重复）。
 *   - 成功态返回初始状态标签（后端状态机 label）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { releaseOrderCreate, type ReleaseOrderCreateResponse } from '../releaseordercreate/releaseordercreate.api';

export default function ReleaseOrderCreatePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [version, setVersion] = useState('');
  const [environment, setEnvironment] = useState('STAGING');
  const [projectCode, setProjectCode] = useState('');
  const [result, setResult] = useState<ReleaseOrderCreateResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '' || version === '' || projectCode === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await releaseOrderCreate(token, { code, version, environment, projectCode });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="release-order-create-page">
      <h1>发布单创建</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="release-order-create-form" aria-label="发布单创建">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            发布单码
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            版本
            <input value={version} onChange={(e) => setVersion(e.target.value)} required />
          </label>
          <label>
            环境
            <select value={environment} onChange={(e) => setEnvironment(e.target.value)}>
              <option value="DEV">DEV（开发）</option>
              <option value="STAGING">STAGING（预发）</option>
              <option value="PROD">PROD（生产）</option>
            </select>
          </label>
          <label>
            项目码
            <input value={projectCode} onChange={(e) => setProjectCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            创建发布单
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已创建发布单 <strong>{result.code}</strong>（初始状态 {result.status}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
