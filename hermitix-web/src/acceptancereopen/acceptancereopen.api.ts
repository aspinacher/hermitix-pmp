/**
 * acceptancereopen.api.ts —— 「验收重开」接口客户端（FR-M15 / G181 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit ReleaseController：
 *   - POST /api/v1/release/acceptances/{code}/items/{req}/reopen
 *     → 200 {acceptance,requirement} / 409 {message:对象不存在|状态机拒绝} / 403 {message:无权限}
 *   （无请求体——重开为关键状态变更，由后端状态机判定，前端不本地编合法重开）
 *
 * 权限口径（FR-M02 接口侧＋发布域按项目维度判定）：重开需 release:write（后端按
 * 验收单解析项目码参与判定）——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit ReleaseController） */
export const ACCEPTANCE_REOPEN_ENDPOINTS = {
  reopen: (code: string, req: string): string =>
    `/api/v1/release/acceptances/${encodeURIComponent(code)}/items/${encodeURIComponent(req)}/reopen`,
} as const;

/** 重开响应（acceptance 验收单码；requirement 需求码——两端回显） */
export interface AcceptanceReopenResponse {
  readonly acceptance: string;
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

/** 重开验收需求（200 返回两端回显；403/409 透出领域文案） */
export async function acceptanceReopen(
  token: string,
  code: string,
  req: string,
): Promise<AcceptanceReopenResponse> {
  return send<AcceptanceReopenResponse>(ACCEPTANCE_REOPEN_ENDPOINTS.reopen(code, req), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
  });
}
