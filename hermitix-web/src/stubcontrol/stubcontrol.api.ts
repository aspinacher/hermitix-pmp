/**
 * stubcontrol.api.ts —— 「挡板启动/停机」接口客户端（FR-M16 / G112 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit StubController：
 *   - POST /api/v1/release/stubs/{code}/startup → 200 {code,state}
 *   - POST /api/v1/release/stubs/{code}/shutdown → 200 {code,state}
 *     （409 {message:对象不存在|状态机拒绝} / 403 {message:无权限}）
 *
 * 权限口径（FR-M02）：启动/停机需 stub:write（运行态变更留痕）——403 由后端统一拒绝，
 * 前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit StubController） */
export const STUB_CONTROL_ENDPOINTS = {
  start: (code: string): string => `/api/v1/release/stubs/${encodeURIComponent(code)}/startup`,
  stop: (code: string): string => `/api/v1/release/stubs/${encodeURIComponent(code)}/shutdown`,
} as const;

/** 状态变更响应（state 为变更后状态） */
export interface StubControlResponse {
  readonly code: string;
  readonly state: string;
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

/** 启动挡板（200 返回状态；403/409 透出领域文案） */
export async function stubStart(token: string, code: string): Promise<StubControlResponse> {
  return send<StubControlResponse>(STUB_CONTROL_ENDPOINTS.start(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
  });
}

/** 停机挡板（200 返回状态；403/409 透出领域文案） */
export async function stubStop(token: string, code: string): Promise<StubControlResponse> {
  return send<StubControlResponse>(STUB_CONTROL_ENDPOINTS.stop(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
  });
}
