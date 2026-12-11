/**
 * CaseReviewImportPage.tsx —— 「用例评审导入」页（FR-M10 / G144 CRUD 批次续）。
 *
 * 口径：
 *   - 导入为后端写操作（casereview:write 权限判定在后端）：前端不本地补偿。
 *   - **动态行批量导入**（行增删）；403/409 透出领域文案（无权限/导入失败）。
 *   - 成功态显示 imported 成功计数与 failures 失败清单（后端判定前端只展示——
 *     部分失败仍返回 201，禁把部分失败当整体失败）。
 *   - 错误态 fail-closed 显式呈现（禁留白屏）。
 */

import { useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { caseReviewImport, type CaseReviewImportResponse } from '../casereviewimport/casereviewimport.api';

interface ImportRow {
  readonly code: string;
  readonly title: string;
  readonly module: string;
  readonly projectCode: string;
}

const EMPTY_ROW: ImportRow = { code: '', title: '', module: '', projectCode: '' };

export default function CaseReviewImportPage(): React.JSX.Element {
  const { token } = useAuth();
  const [rows, setRows] = useState<readonly ImportRow[]>([EMPTY_ROW]);
  const [result, setResult] = useState<CaseReviewImportResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  function updateRow(index: number, patch: Partial<ImportRow>): void {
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
    if (token === null) {
      return;
    }
    const validRows = rows.filter((row) => row.code !== '');
    if (validRows.length === 0) {
      return;
    }
    setBusy(true);
    setError(null);
    setResult(null);
    try {
      const data = await caseReviewImport(token, validRows);
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '请求失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="case-review-import-page">
      <h1>用例评审导入</h1>
      {error !== null ? (
        <div className="page-error" role="alert">
          {error}
        </div>
      ) : null}
      <section className="case-review-import-form" aria-label="用例评审导入">
        <form onSubmit={(e) => void onSubmit(e)}>
          <table>
            <thead>
              <tr>
                <th>用例编号</th>
                <th>标题</th>
                <th>模块</th>
                <th>项目码</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((row, index) => (
                <tr key={index}>
                  <td>
                    <input value={row.code} onChange={(e) => updateRow(index, { code: e.target.value })} />
                  </td>
                  <td>
                    <input value={row.title} onChange={(e) => updateRow(index, { title: e.target.value })} />
                  </td>
                  <td>
                    <input value={row.module} onChange={(e) => updateRow(index, { module: e.target.value })} />
                  </td>
                  <td>
                    <input value={row.projectCode} onChange={(e) => updateRow(index, { projectCode: e.target.value })} />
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
          <div className="case-review-import-actions">
            <button type="button" onClick={addRow}>
              添加行
            </button>
            <button type="submit" disabled={busy}>
              导入用例
            </button>
          </div>
        </form>
        {result !== null ? (
          <div className="submit-result">
            <p>
              已导入 <strong>{String(result.imported)}</strong> 条
              {result.failures.length > 0 ? `，失败 ${String(result.failures.length)} 条` : ''}
            </p>
            {result.failures.length > 0 ? (
              <ul className="import-failures">
                {result.failures.map((item, index) => (
                  <li key={index}>{item}</li>
                ))}
              </ul>
            ) : null}
          </div>
        ) : null}
      </section>
    </main>
  );
}
