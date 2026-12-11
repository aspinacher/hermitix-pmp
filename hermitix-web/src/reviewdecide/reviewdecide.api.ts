/**
 * reviewdecide.api.ts —— 「评审决定」接口客户端（FR-M11 / G147 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit ReviewController：
 *   - POST /api/v1/mgmt/reviews/{code}/approval —— 通过
 *   - POST /api/v1/mgmt/reviews/{code}/rejection —— 驳回
 *     → 200 {code,status} / 409 {message:未解决意见拦截|对象不存在} / 403 {message:无权限}
 *   （通过：有未解决意见→409 拦截；驳回：无未解决意见→409 拦截——后端领域守卫）
 *
 * 权限口径（FR-M02 接口侧＋关键状态变更）：决定需 **review:decide**（关键决策独立授权，
 * 与 review:write 分离）——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit ReviewController） */
export const REVIEW_DECIDE_ENDPOINTS = {
  approval: (code: string): string => `/api/v1/mgmt/reviews/${encodeURIComponent(code)}/approval`,
  rejection: (code: string): string => `/api/v1/mgmt/reviews/${encodeURIComponent(code)}/rejection`,
} as const;

/** 决定响应（status 为决定后状态 label） */
export interface ReviewDecideResponse {
  readonly code: string;
  readonly status: string;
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

/** 评审通过（需 review:decide；有未解决意见→409 领域文案拦截） */
export async function reviewApprove(token: string, code: string): Promise<ReviewDecideResponse> {
  return send<ReviewDecideResponse>(REVIEW_DECIDE_ENDPOINTS.approval(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
  });
}

/** 评审驳回（需 review:decide；无未解决意见→409 领域文案拦截） */
export async function reviewReject(token: string, code: string): Promise<ReviewDecideResponse> {
  return send<ReviewDecideResponse>(REVIEW_DECIDE_ENDPOINTS.rejection(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
  });
}
