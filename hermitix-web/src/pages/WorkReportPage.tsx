/**
 * WorkReportPage.tsx —— 「工作汇报登记」页（FR-M08 / G128 CRUD 批次续）。
 *
 * 口径：
 *   - 登记为后端写操作（collab:write 权限判定在后端）：前端不本地补偿。
 *   - 表单四字段（迭代编号/汇报标识可空/人员可空/内容必填——标识留空＝后端 nanoTime
 *     兜底，人员留空＝后端当前用户兜底，内容必填）。
 *   - 403/409 透出领域文案（无权限/对象不存在/内容空）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { workReportLog, type WorkReportResponse } from '../workreport/workreport.api';

export default function WorkReportPage(): React.JSX.Element {
  const { token } = useAuth();
  const [iterationCode, setIterationCode] = useState('');
  const [reportId, setReportId] = useState('');
  const [person, setPerson] = useState('');
  const [content, setContent] = useState('');
  const [result, setResult] = useState<WorkReportResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || iterationCode === '' || content === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await workReportLog(token, iterationCode, {
        id: reportId === '' ? null : reportId,
        person: person === '' ? null : person,
        content,
      });
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="workreport-page">
      <h1>工作汇报登记</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="workreport-form" aria-label="工作汇报登记">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            迭代编号
            <input value={iterationCode} onChange={(e) => setIterationCode(e.target.value)} required />
          </label>
          <label>
            汇报标识（留空＝自动生成）
            <input value={reportId} onChange={(e) => setReportId(e.target.value)} />
          </label>
          <label>
            人员（留空＝当前用户）
            <input value={person} onChange={(e) => setPerson(e.target.value)} />
          </label>
          <label>
            汇报内容
            <textarea value={content} onChange={(e) => setContent(e.target.value)} required rows={5} />
          </label>
          <button type="submit" disabled={busy}>
            登记汇报
          </button>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              汇报 <strong>{result.id}</strong> 已登记（人员 {result.person}）
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
