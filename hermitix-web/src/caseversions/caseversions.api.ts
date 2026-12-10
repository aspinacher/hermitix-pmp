/**
 * caseversions.api.ts —— 「用例版本历史」接口客户端（FR-M10 版本历史 / G80 前端切片）。
 *
 * 契约真源＝hermitix-orbit CaseController：
 *   - GET /api/v1/testing/cases/{code}/versions → 200 {items:[{version,note,author,steps}], total}
 *     （空列表＝正常业务态 200；403 无权限；409 对象不存在）
 *
 * 权限口径（FR-M02）：查看需 case:read——403 由后端统一拒绝，前端不本地补偿。
 * 新建版本与恢复需 case:write（本页只读，不触发写操作）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CaseController） */
export const CASE_VERSION_ENDPOINTS = {
  list: (code: string): string => `/api/v1/testing/cases/${encodeURIComponent(code)}/versions`,
} as const;

/** 版本行（version 为版本号；steps 为步骤数） */
export interface CaseVersionRow {
  readonly version: number;
  readonly note: string;
  readonly author: string;
  readonly steps: number;
}

export interface CaseVersionListResponse {
  readonly items: readonly CaseVersionRow[];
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

/** 拉取某用例版本历史（空列表＝正常业务态） */
export async function caseVersionList(token: string, code: string): Promise<CaseVersionListResponse> {
  return send<CaseVersionListResponse>(CASE_VERSION_ENDPOINTS.list(code), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
