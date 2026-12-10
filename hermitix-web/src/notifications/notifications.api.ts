/**
 * notifications.api.ts —— 「通知列表」接口客户端（FR-M13 / G63 前端切片）。
 *
 * 契约真源＝hermitix-orbit NotificationController：
 *   - GET /api/v1/mgmt/notifications?recipient={user}
 *     → 200 {items:[{id,eventRef,recipientId,channel,read}], total}
 *     （空列表＝正常业务态 200，禁把 409 门禁口径误用于运行时 API）
 *
 * 口径（FR-M13 通知个人域）：前端按当前登录用户名作为 recipient 查询——
 * 查看需 notification:read（403 由后端统一拒绝，前端不本地补偿）；
 * 发送与已读回执需 notification:write（本页只读，不触发写操作）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit NotificationController） */
export const NOTIFICATION_ENDPOINTS = {
  list: (recipient: string): string => `/api/v1/mgmt/notifications?recipient=${encodeURIComponent(recipient)}`,
} as const;

/** 通知行（后端字段直映；read 为已读回执布尔） */
export interface NotificationRow {
  readonly id: string;
  readonly eventRef: string;
  readonly recipientId: string;
  readonly channel: string;
  readonly read: boolean;
}

export interface NotificationListResponse {
  readonly items: readonly NotificationRow[];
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

/** 按接收人拉取通知列表（空列表＝正常业务态） */
export async function notificationList(token: string, recipient: string): Promise<NotificationListResponse> {
  return send<NotificationListResponse>(NOTIFICATION_ENDPOINTS.list(recipient), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
