/**
 * charterattach.api.ts —— 「立项单关联需求」接口客户端（FR-M06 / G124 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit CharterController：
 *   - POST /api/v1/mgmt/charters/{code}/requirements/{req}
 *     → 201 {charter,requirement} / 409 {message:对象不存在|重复} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：关联需 charter:write——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CharterController） */
export const CHARTER_ATTACH_ENDPOINTS = {
  attach: (code: string, req: string): string =>
    `/api/v1/mgmt/charters/${encodeURIComponent(code)}/requirements/${encodeURIComponent(req)}`,
} as const;

/** 关联响应（charter/requirement 为两端回显） */
export interface CharterAttachResponse {
  readonly charter: string;
  readonly requirement: string;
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

/** 关联需求到立项单（201 返回两端回显；403/409 透出领域文案） */
export async function charterAttach(
  token: string,
  code: string,
  requirementCode: string,
): Promise<CharterAttachResponse> {
  return send<CharterAttachResponse>(CHARTER_ATTACH_ENDPOINTS.attach(code, requirementCode), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
  });
}
