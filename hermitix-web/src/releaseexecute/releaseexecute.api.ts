/**
 * releaseexecute.api.ts —— 「发布执行」接口客户端（FR-M15 / G177 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit ReleaseController：
 *   - POST /api/v1/release/orders/{code}/release
 *     → 200 {code,status} / 409 {message:对象不存在|状态机拒绝} / 403 {message:无权限}
 *   （无请求体——发布执行为关键状态变更，由后端状态机判定，前端不本地编合法执行）
 *
 * 权限口径（FR-M02 接口侧＋发布域按项目维度判定）：执行需 release:write（后端按
 * 发布单解析项目码参与判定）——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit ReleaseController） */
export const RELEASE_EXECUTE_ENDPOINTS = {
  release: (code: string): string => `/api/v1/release/orders/${encodeURIComponent(code)}/release`,
} as const;

/** 执行响应（status 为执行后状态 label——后端状态机判定） */
export interface ReleaseExecuteResponse {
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

/** 执行发布（200 返回执行后状态 label；403/409 透出领域文案） */
export async function releaseExecute(token: string, code: string): Promise<ReleaseExecuteResponse> {
  return send<ReleaseExecuteResponse>(RELEASE_EXECUTE_ENDPOINTS.release(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
  });
}
