/**
 * caseexecutions.api.ts —— 「用例执行历史」接口客户端（FR-M10 执行记录 / G81 前端切片）。
 *
 * 契约真源＝hermitix-orbit CaseController：
 *   - GET /api/v1/testing/cases/{code}/executions → 200 {items:[{id,caseVersion,verdict,executor}], total}
 *     （空列表＝正常业务态 200；403 无权限）
 *
 * 权限口径（FR-M02）：查看需 case:read——403 由后端统一拒绝，前端不本地补偿。
 * 提交执行记录需 case:write（本页只读，不触发写操作）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CaseController） */
export const CASE_EXECUTION_ENDPOINTS = {
  list: (code: string): string => `/api/v1/testing/cases/${encodeURIComponent(code)}/executions`,
} as const;

/** 执行行（id 为执行标识；caseVersion 为执行时版本；verdict 为判定 label） */
export interface CaseExecutionRow {
  readonly id: string;
  readonly caseVersion: number;
  readonly verdict: string;
  readonly executor: string;
}

export interface CaseExecutionListResponse {
  readonly items: readonly CaseExecutionRow[];
  readonly total: number;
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

/** 拉取某用例执行历史（空列表＝正常业务态） */
export async function caseExecutionList(token: string, code: string): Promise<CaseExecutionListResponse> {
  return send<CaseExecutionListResponse>(CASE_EXECUTION_ENDPOINTS.list(code), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
