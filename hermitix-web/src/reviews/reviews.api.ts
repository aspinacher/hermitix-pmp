/**
 * reviews.api.ts —— 「评审单列表」接口客户端（FR-M06 / G56 前端切片）。
 *
 * 契约真源＝hermitix-orbit ReviewController：
 *   - GET /api/v1/mgmt/reviews → 200 {items:[{code,targetCode,kind,owner,status}], total}
 *     / 409 {message:评审单列表为空} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：查询需 review:read——403 由后端统一拒绝，前端不本地补偿。
 * 空态（409 数据未初始化）语义保留。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit ReviewController） */
export const REVIEW_ENDPOINTS = {
  list: '/api/v1/mgmt/reviews',
} as const;

/** 评审单行（后端字段直映；kind/status 为后端 label） */
export interface ReviewRow {
  readonly code: string;
  readonly targetCode: string;
  readonly kind: string;
  readonly owner: string;
  readonly status: string;
}

export interface ReviewListResponse {
  readonly items: readonly ReviewRow[];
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

/** 拉取评审单列表（空态为 409 数据未初始化） */
export async function reviewList(token: string): Promise<ReviewListResponse> {
  return send<ReviewListResponse>(REVIEW_ENDPOINTS.list, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
