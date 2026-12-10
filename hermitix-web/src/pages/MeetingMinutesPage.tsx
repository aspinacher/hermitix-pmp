/**
 * MeetingMinutesPage.tsx —— 「会议纪要反查」页（FR-M08 会议纪要 / G90 前端切片）。
 *
 * 口径：
 *   - 结果为后端返回（collab:read 权限判定在后端）：前端不本地补偿。
 *   - 查询表单：输入会议编号→关联纪要文档（409＝未关联纪要，透出领域文案）。
 *   - 关联纪要需 collab:write——本页只读，不触发写操作。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { meetingMinutes, type MinutesResponse } from '../minutes/minutes.api';

export default function MeetingMinutesPage(): React.JSX.Element {
  const { token } = useAuth();
  const [meetingCode, setMeetingCode] = useState('');
  const [result, setResult] = useState<MinutesResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onQuery(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || meetingCode === '') {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await meetingMinutes(token, meetingCode);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="meeting-minutes-page">
      <h1>会议纪要反查</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="minutes-query" aria-label="会议纪要反查">
        <form onSubmit={(e) => void onQuery(e)}>
          <label>
            会议编号
            <input value={meetingCode} onChange={(e) => setMeetingCode(e.target.value)} required />
          </label>
          <button type="submit" disabled={busy}>
            反查纪要
          </button>
        </form>
        {result !== null ? (
          <div className="minutes-result">
            <p className="minutes-meeting">
              会议 <strong>{result.meeting}</strong>
            </p>
            <p className="minutes-doc">
              关联纪要文档：<strong>{result.minutesDoc}</strong>
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
