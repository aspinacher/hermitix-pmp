/**
 * UiTestCaseSavePage.tsx —— 「UI 测试用例保存」页（FR-M19 / G134 CRUD 批次续）。
 *
 * 口径：
 *   - 保存为后端写操作（uitest:write 权限判定在后端，用例与基线留痕）：前端不本地补偿。
 *   - 表单三字段（用例编号/驱动器下拉/脚本多行）；403/409 透出领域文案（无权限/重复）。
 *   - 成功态返回后端分配版本号（前端禁本地生成版本号猜测）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { uiCaseSave, type UiCaseSaveResponse } from '../uitestsave/uitestsave.api';

export default function UiTestCaseSavePage(): React.JSX.Element {
  const { token } = useAuth();
  const [code, setCode] = useState('');
  const [driver, setDriver] = useState('chrome');
  const [script, setScript] = useState('');
  const [result, setResult] = useState<UiCaseSaveResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || code === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await uiCaseSave(token, { code, driver, script });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="ui-test-case-save-page">
      <h1>UI 测试用例保存</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="ui-test-case-save-form" aria-label="UI 测试用例保存">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            用例编号
            <input value={code} onChange={(e) => setCode(e.target.value)} required />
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
            脚本
            <textarea
              value={script}
              onChange={(e) => setScript(e.target.value)}
              rows={6}
            />
          </label>
          <button type="submit" disabled={busy}>
            保存用例
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              用例 <strong>{result.code}</strong> 已保存（版本 v{result.version}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
