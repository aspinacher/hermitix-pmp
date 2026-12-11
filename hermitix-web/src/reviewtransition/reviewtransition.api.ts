/**
 * reviewtransition.api.ts —— 「评审状态迁移」接口客户端（FR-M11 / G146 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit ReviewController：
 *   - POST /api/v1/mgmt/reviews/{code}/transitions {target}
 *     → 200 {code,status} / 409 {message:对象不存在|非法状态|状态机拒绝} / 403 {message:无权限}
 *
 * 权限口径（FR-M02 接口侧＋关键状态变更）：迁移需 review:write——403 由后端统一拒绝，
 * 前端不本地补偿。target 为 ReviewStatus 枚举名。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit ReviewController） */
export const REVIEW_TRANSITION_ENDPOINTS = {
  transition: (code: string): string => `/api/v1/mgmt/reviews/${encodeURIComponent(code)}/transitions`,
} as const;

/** 迁移请求体（target 为 ReviewStatus 枚举名） */
export interface ReviewTransitionRequest {
  readonly target: string;
}

/** 迁移响应（status 为迁移后状态 label） */
export interface ReviewTransitionResponse {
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

/** 迁移评审状态（200 返回迁移后状态 label；403/409 透出领域文案） */
export async function reviewTransition(
  token: string,
  code: string,
  request: ReviewTransitionRequest,
): Promise<ReviewTransitionResponse> {
  return send<ReviewTransitionResponse>(REVIEW_TRANSITION_ENDPOINTS.transition(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
