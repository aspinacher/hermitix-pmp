/**
 * cases.api.ts —— 「用例列表」接口客户端（FR-M10 / G48 前端切片）。
 *
 * 契约真源＝hermitix-orbit CaseController：
 *   - GET /api/v1/testing/cases → 200 {items:[{code,title,module,projectCode,currentVersion,status,referenced}], total}
 *     / 409 {message:用例列表为空} / 403 {message:无权限}
 *
 * 读裁剪口径（FR-M19＋FR-M27，后端已落地）：列表按调用者可见项目返回——
 * 前端不做二次过滤，也不对 403 做本地补偿（禁自行过滤与计数补偿）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CaseController） */
export const CASE_ENDPOINTS = {
  list: '/api/v1/testing/cases',
} as const;

/** 用例行（后端字段直映；projectCode 为读裁剪依据，后端恒透出） */
export interface CaseRow {
  readonly code: string;
  readonly title: string;
  readonly module: string;
  readonly projectCode: string | null;
  readonly currentVersion: number;
  readonly status: string;
  readonly referenced: boolean;
}

export interface CaseListResponse {
  readonly items: readonly CaseRow[];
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

/** 拉取用例列表（后端已按调用者可见项目裁剪；空态为 409 数据未初始化） */
export async function caseList(token: string): Promise<CaseListResponse> {
  return send<CaseListResponse>(CASE_ENDPOINTS.list, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
