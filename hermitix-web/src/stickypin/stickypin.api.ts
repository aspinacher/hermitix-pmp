/**
 * stickypin.api.ts —— 「看板便签置顶切换」接口客户端（FR-M08 / G127 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit CollaborationController：
 *   - POST /api/v1/mgmt/collab/stickies/{stickyId}/pin
 *     → 200 {id,pinned} / 409 {message:对象不存在} / 403 {message:无权限}
 *   （togglePin 语义——每次调用翻转置顶状态，返回翻转后布尔）
 *
 * 权限口径（FR-M02）：置顶切换需 collab:write——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CollaborationController） */
export const STICKY_PIN_ENDPOINTS = {
  pin: (stickyId: string): string => `/api/v1/mgmt/collab/stickies/${encodeURIComponent(stickyId)}/pin`,
} as const;

/** 置顶切换响应（pinned 为翻转后布尔） */
export interface StickyPinResponse {
  readonly id: string;
  readonly pinned: boolean;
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

/** 切换看板便签置顶（togglePin 语义——200 返回翻转后布尔；403/409 透出领域文案） */
export async function stickyPinToggle(token: string, stickyId: string): Promise<StickyPinResponse> {
  return send<StickyPinResponse>(STICKY_PIN_ENDPOINTS.pin(stickyId), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
  });
}
