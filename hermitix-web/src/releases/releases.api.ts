/**
 * releases.api.ts —— 「发布单列表」接口客户端（FR-M07 / G52 前端切片）。
 *
 * 契约真源＝hermitix-orbit ReleaseController：
 *   - GET /api/v1/release/orders → 200 {items:[{code,version,environment,status}], total}
 *     / 409 {message:发布单列表为空} 
 *
 * 条目裁剪口径（FR-M27，后端已落地）：发布单按调用者可见项目裁剪（组织成员口径）——
 * 前端不做二次过滤，也不做计数补偿（禁自行过滤）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit ReleaseController） */
export const RELEASE_ENDPOINTS = {
  orders: '/api/v1/release/orders',
} as const;

/** 发布单行（后端字段直映；projectCode 由后端裁剪，行内不透出——与测试域列表不同） */
export interface ReleaseOrderRow {
  readonly code: string;
  readonly version: string;
  readonly environment: string;
  readonly status: string;
}

export interface ReleaseListResponse {
  readonly items: readonly ReleaseOrderRow[];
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

/** 拉取发布单列表（后端已按调用者可见项目裁剪；全量空为 409 数据未初始化） */
export async function releaseOrders(token: string): Promise<ReleaseListResponse> {
  return send<ReleaseListResponse>(RELEASE_ENDPOINTS.orders, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
