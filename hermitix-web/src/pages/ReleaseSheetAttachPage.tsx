/**
 * ReleaseSheetAttachPage.tsx —— 「发布清单挂接」页（FR-M15 / G175 CRUD 批次续）。
 *
 * 口径：
 *   - 挂接为后端写操作（release:write 权限判定在后端，发布域按项目维度）：前端不本地补偿。
 *   - 请求体为检查项码字符串数组（契约真源 List<String>）——动态行编辑，提交前过滤空行。
 *   - 403/409 透出领域文案（无权限/对象不存在——检查项存在性由后端判定，前端不本地校验）。
 *   - 成功态返回发布单码回显。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { releaseSheetAttach, type ReleaseSheetAttachResponse } from '../releasesheetattach/releasesheetattach.api';

export default function ReleaseSheetAttachPage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [itemCodes, setItemCodes] = useState('');
  const [result, setResult] = useState<ReleaseSheetAttachResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '') {
      return;
    }
    const codes = itemCodes
      .split(/[\n,;]/)
      .map((line) => line.trim())
      .filter((line) => line.length > 0);
    if (codes.length === 0) {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await releaseSheetAttach(token, code, codes);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="release-sheet-attach-page">
      <h1>发布清单挂接</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="release-sheet-attach-form" aria-label="发布清单挂接">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            发布单码
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
          </label>
          <label>
            检查项码清单（每行一个，或以逗号分隔）
            <textarea
              value={itemCodes}
              onChange={(e) => setItemCodes(e.target.value)}
              rows={6}
              placeholder={"CHK-1\nCHK-2\nCHK-3"}
              required
            />
          </label>
          <button type="submit" disabled={busy}>
            挂接清单
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              发布单 <strong>{result.releaseCode}</strong> 清单已挂接
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
