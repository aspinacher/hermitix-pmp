/**
 * casecreate.api.ts —— 「用例创建」接口客户端（FR-M10 / G103 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit CaseController：
 *   - POST /api/v1/testing/cases {code,title,module,projectCode}
 *     → 201 {code,status} / 409 {message:重复} / 403 {message:无权限}
 *
 * 归属口径（FR-M27）：case:write 项目视图判定在后端（projectCode null-safe），
 * 403/409 领域文案透出，前端禁本地编造。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CaseController） */
export const CASE_CREATE_ENDPOINTS = {
  create: '/api/v1/testing/cases',
} as const;

/** 创建请求体（code/title/module/projectCode 四字段——projectCode 必填） */
export interface CaseCreateRequest {
  readonly code: string;
  readonly title: string;
  readonly module: string;
  readonly projectCode: string;
}

/** 创建响应（status 为初始状态 label） */
export interface CaseCreateResponse {
  readonly code: string;
  readonly status: string;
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

/** 创建用例（201 返回初始状态；403/409 透出领域文案） */
export async function caseCreate(
  token: string,
  request: CaseCreateRequest,
): Promise<CaseCreateResponse> {
  return send<CaseCreateResponse>(CASE_CREATE_ENDPOINTS.create, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
