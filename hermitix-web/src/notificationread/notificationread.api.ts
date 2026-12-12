/**
 * notificationread.api.ts —— 「通知已读回执」接口客户端（FR-M14 / G185 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit NotificationController：
 *   - POST /api/v1/mgmt/notifications/{id}/read
 *     → 200 {id,read} / 409 {message:对象不存在} / 403 {message:无权限}
 *   （无请求体——已读回执由后端状态机推进，前端不本地置真）
 *
 * 权限口径（FR-M02 接口侧＋通知个人域）：已读回执需 notification:write——
 * 查看列表需 notification:read，发送与已读回执需 notification:write，统一 403 统一文案。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit NotificationController） */
export const NOTIFICATION_READ_ENDPOINTS = {
  markRead: (id: string): string => `/api/v1/mgmt/notifications/${encodeURIComponent(id)}/read`,
} as const;

/** 已读响应（id 通知标识；read 已读布尔——后端状态机推进） */
export interface NotificationReadResponse {
  readonly id: string;
  readonly read: boolean;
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

/** 标记通知已读（200 返回已读布尔；403/409 透出领域文案） */
export async function notificationMarkRead(token: string, id: string): Promise<NotificationReadResponse> {
  return send<NotificationReadResponse>(NOTIFICATION_READ_ENDPOINTS.markRead(id), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
  });
}
