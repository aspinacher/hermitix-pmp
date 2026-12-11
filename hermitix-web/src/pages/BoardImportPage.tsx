/**
 * BoardImportPage.tsx —— 「看板卡片导入」页（FR-M08 / G130 CRUD 批次续）。
 *
 * 口径：
 *   - 导入为后端写操作（collab:write 权限判定在后端）：前端不本地补偿。
 *   - **批量导入语义**：请求体为卡片数组，单页提交至少一张卡片；imported 返回
 *     成功导入计数（后端口径）。
 *   - 表单动态行（卡片标识/标题/列名默认「待处理」），支持增删行；403/409 透出领域文案。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { boardImport, type BoardImportResponse } from '../boardimport/boardimport.api';

interface CardRow {
  readonly id: string;
  readonly title: string;
  readonly column: string;
}

const EMPTY_ROW: CardRow = { id: '', title: '', column: '待处理' };

export default function BoardImportPage(): React.JSX.Element {
  const { token } = useAuth();
  const [iterationCode, setIterationCode] = useState('');
  const [rows, setRows] = useState<readonly CardRow[]>([EMPTY_ROW]);
  const [result, setResult] = useState<BoardImportResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  function updateRow(index: number, patch: Partial<CardRow>): void {
    setRows((prev) => prev.map((row, i) => (i === index ? { ...row, ...patch } : row)));
  }

  function addRow(): void {
    setRows((prev) => [...prev, EMPTY_ROW]);
  }

  function removeRow(index: number): void {
    setRows((prev) => (prev.length <= 1 ? prev : prev.filter((_, i) => i !== index)));
  }

  async function onSubmit(event: React.FormEvent): Promise<void> {
    event.preventDefault();
    if (token === null || iterationCode === '') {
      return;
    }
    const cards = rows.filter((row) => row.id !== '' && row.title !== '');
    if (cards.length === 0) {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await boardImport(token, iterationCode, cards);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="board-import-page">
      <h1>看板卡片导入</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="board-import-form" aria-label="看板卡片导入">
        <form onSubmit={(e) => void onSubmit(e)}>
          <label>
            迭代编号
            <input value={iterationCode} onChange={(e) => setIterationCode(e.target.value)} required />
          </label>
          <table>
            <thead>
              <tr>
                <th>卡片标识</th>
                <th>标题</th>
                <th>列名</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((row, index) => (
                <tr key={index}>
                  <td>
                    <input value={row.id} onChange={(e) => updateRow(index, { id: e.target.value })} />
                  </td>
                  <td>
                    <input value={row.title} onChange={(e) => updateRow(index, { title: e.target.value })} />
                  </td>
                  <td>
                    <input value={row.column} onChange={(e) => updateRow(index, { column: e.target.value })} />
                  </td>
                  <td>
                    <button type="button" disabled={rows.length <= 1} onClick={() => removeRow(index)}>
                      删除
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          <div className="board-import-actions">
            <button type="button" onClick={addRow}>
              添加卡片
            </button>
            <button type="submit" disabled={busy}>
              导入看板
            </button>
          </div>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              迭代 <strong>{result.iteration}</strong> 已导入 <strong>{String(result.imported)}</strong> 张卡片
            </p>
          </div>
        ) : null}
      </section>
    </main>
  );
}
