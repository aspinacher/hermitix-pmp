/**
 * deliveryread.api.ts —— 「交付已读回执」接口客户端（FR-M14 / G186 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit DeliveryController：
 *   - POST /api/v1/mgmt/delivery/{id}/read
 *     → 200 {id,state} / 409 {message:对象不存在} / 403 {message:无权限}
 *   （无请求体——已读回执由后端状态机推进，前端不本地置真）
 *
 * 权限口径（FR-M02 接口侧＋送达个人域）：已读回执需 delivery:write——
 * 查看送达计数需 delivery:read，投递与已读回执需 delivery:write，统一 403 统一文案。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit DeliveryController） */
export const DELIVERY_READ_ENDPOINTS = {
  markRead: (id: string): string => `/api/v1/mgmt/delivery/${encodeURIComponent(id)}/read`,
} as const;

/** 已读响应（id 交付标识；state 状态标签——后端状态机推进） */
export interface DeliveryReadResponse {
  readonly id: string;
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

/** 标记交付已读（200 返回状态标签；403/409 透出领域文案） */
export async function deliveryMarkRead(token: string, id: string): Promise<DeliveryReadResponse> {
  return send<DeliveryReadResponse>(DELIVERY_READ_ENDPOINTS.markRead(id), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
  });
}
