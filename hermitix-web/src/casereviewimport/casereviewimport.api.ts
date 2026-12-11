/**
 * casereviewimport.api.ts —— 「用例评审导入」接口客户端（FR-M10 / G144 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit CaseReviewController：
 *   - POST /api/v1/testing/case-reviews/case-imports [{code,title,module,projectCode}...]
 *     → 201 {imported,failures} / 409 {message:对象不存在|导入失败} / 403 {message:无权限}
 *   （批量导入语义：rows 为 Map 数组；imported 成功计数；failures 失败清单）
 *
 * 权限口径（FR-M02 接口侧＋FR-M10）：导入需 casereview:write——403 由后端统一拒绝，
 * 前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CaseReviewController） */
export const CASE_REVIEW_IMPORT_ENDPOINTS = {
  import: '/api/v1/testing/case-reviews/case-imports',
} as const;

/** 导入行（Map 形态——与后端 row.getOrDefault 口径一致；字段均可缺省由后端兜底空串） */
export interface CaseReviewImportRow {
  readonly code: string;
  readonly title: string;
  readonly module: string;
  readonly projectCode: string;
}

/** 导入响应（imported 成功计数；failures 失败清单——后端判定前端只展示） */
export interface CaseReviewImportResponse {
  readonly imported: number;
  readonly failures: readonly string[];
}

async function readErrorMessage(response: Response, fallback: string): Promise<string> {
  try {
    const body = (await response.json()) as { message?: string };
    if (body && typeof body.message === 'string' && body.message.length > 0) {
      return body.message;
    }
  } catch {
    // 响应体非 JSON 或已损坏：用统一兜底文案
  }
  return fallback;
}

async function send<T>(path: string, init: RequestInit): Promise<T> {
  let response: Response;
  try {
    response = await fetch(path, {
      ...init,
      headers: { Accept: 'application/json', ...(init.headers ?? {}) },
    });
  } catch (error) {
    throw new AuthNetworkError('无法连接后端服务，请确认后端已启动', error);
  }
  if (!response.ok) {
    throw new AuthError(await readErrorMessage(response, '请求失败，请稍后重试'), response.status);
  }
  return (await response.json()) as T;
}

/** 批量导入评审用例（201 返回成功计数与失败清单；403/409 透出领域文案） */
export async function caseReviewImport(
  token: string,
  rows: readonly CaseReviewImportRow[],
): Promise<CaseReviewImportResponse> {
  const data = await send<{ imported: number; failures: string[] }>(
    CASE_REVIEW_IMPORT_ENDPOINTS.import,
    {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
      body: JSON.stringify(rows),
    },
  );
  return { imported: data.imported, failures: data.failures ?? [] };
}
