/**
 * acceptancecomplete.api.ts —— 「验收完成」接口客户端（FR-M15 / G183 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit ReleaseController：
 *   - POST /api/v1/release/acceptances/{code}/completion
 *     → 200 {code,completed} / 409 {message:对象不存在|状态机拒绝} / 403 {message:无权限}
 *   （无请求体——验收完成为关键状态变更，由后端状态机判定，前端不本地编合法完成）
 *
 * 权限口径（FR-M02 接口侧＋发布域按项目维度判定）：完成需 release:write（后端按
 * 验收单解析项目码参与判定）——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit ReleaseController） */
export const ACCEPTANCE_COMPLETE_ENDPOINTS = {
  complete: (code: string): string =>
    `/api/v1/release/acceptances/${encodeURIComponent(code)}/completion`,
} as const;

/** 完成响应（code 验收单码；completed 完成后布尔——后端状态机判定） */
export interface AcceptanceCompleteResponse {
  readonly code: string;
  readonly completed: boolean;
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

/** 完成验收单（200 返回完成布尔；403/409 透出领域文案） */
export async function acceptanceComplete(token: string, code: string): Promise<AcceptanceCompleteResponse> {
  return send<AcceptanceCompleteResponse>(ACCEPTANCE_COMPLETE_ENDPOINTS.complete(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
  });
}
