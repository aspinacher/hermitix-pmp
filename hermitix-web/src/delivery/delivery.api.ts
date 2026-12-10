/**
 * delivery.api.ts —— 「送达计数」接口客户端（FR-M13 送达个人域 / G69 前端切片）。
 *
 * 契约真源＝hermitix-orbit DeliveryController：
 *   - GET /api/v1/mgmt/delivery/counts?recipient={user} → 200 {total, read, unread}
 *     （个人域计数；空态＝0 计数正常业务态）
 *
 * 口径（FR-M13 送达个人域）：前端按当前登录用户名作为 recipient 查询——
 * 查看计数需 delivery:read（403 由后端统一拒绝，前端不本地补偿）；
 * 投递与已读回执需 delivery:write（本页只读，不触发写操作）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit DeliveryController） */
export const DELIVERY_ENDPOINTS = {
  counts: (recipient: string): string => `/api/v1/mgmt/delivery/counts?recipient=${encodeURIComponent(recipient)}`,
} as const;

/** 送达计数（个人域三计数） */
export interface DeliveryCountsResponse {
  readonly total: number;
  readonly read: number;
  readonly unread: number;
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

/** 按接收人拉取送达计数（0 计数＝正常业务态） */
export async function deliveryCounts(token: string, recipient: string): Promise<DeliveryCountsResponse> {
  return send<DeliveryCountsResponse>(DELIVERY_ENDPOINTS.counts(recipient), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
