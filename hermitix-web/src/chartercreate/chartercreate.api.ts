/**
 * chartercreate.api.ts —— 「立项单创建」接口客户端（FR-M06 / G100 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit CharterController：
 *   - POST /api/v1/mgmt/charters {code,name} → 201 {code,status}
 *     / 409 {message:重复} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：创建需 charter:write——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CharterController） */
export const CHARTER_CREATE_ENDPOINTS = {
  create: '/api/v1/mgmt/charters',
} as const;

/** 创建请求体（code/name 两字段——立项域全局数据域，无 projectCode） */
export interface CharterCreateRequest {
  readonly code: string;
  readonly name: string;
}

/** 创建响应（status 为初始状态 label） */
export interface CharterCreateResponse {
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

/** 创建立项单（201 返回初始状态；403/409 透出领域文案） */
export async function charterCreate(
  token: string,
  request: CharterCreateRequest,
): Promise<CharterCreateResponse> {
  return send<CharterCreateResponse>(CHARTER_CREATE_ENDPOINTS.create, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
