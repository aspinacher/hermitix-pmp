/**
 * reviewcomment.api.ts —— 「评审评论」接口客户端（FR-M11 / G148 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit ReviewController：
 *   - POST /api/v1/mgmt/reviews/{code}/comments {id,author,content}
 *     → 201 {id,resolved} / 409 {message:对象不存在} / 403 {message:无权限}
 *   - POST /api/v1/mgmt/reviews/comments/{id}/resolve {resolved}
 *     → 200 {id,resolved} / 409 {message:对象不存在} / 403 {message:无权限}
 *
 * 权限口径（FR-M02 接口侧）：登记与标记均需 review:write——403 由后端统一拒绝，
 * 前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit ReviewController） */
export const REVIEW_COMMENT_WRITE_ENDPOINTS = {
  add: (code: string): string => `/api/v1/mgmt/reviews/${encodeURIComponent(code)}/comments`,
  resolve: (id: string): string => `/api/v1/mgmt/reviews/comments/${encodeURIComponent(id)}/resolve`,
} as const;

/** 登记请求体（id 评论标识；author 作者；content 内容） */
export interface ReviewCommentRequest {
  readonly id: string;
  readonly author: string;
  readonly content: string;
}

/** 标记请求体（resolved 是否已解决） */
export interface ReviewCommentResolveRequest {
  readonly resolved: boolean;
}

/** 评论响应（resolved 为当前解决状态布尔） */
export interface ReviewCommentResponse {
  readonly id: string;
  readonly resolved: boolean;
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

/** 登记评审评论（201 返回初始解决状态；403/409 透出领域文案） */
export async function reviewCommentAdd(
  token: string,
  code: string,
  request: ReviewCommentRequest,
): Promise<ReviewCommentResponse> {
  return send<ReviewCommentResponse>(REVIEW_COMMENT_WRITE_ENDPOINTS.add(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}

/** 标记评审评论解决状态（200 返回当前解决布尔；403/409 透出领域文案） */
export async function reviewCommentResolve(
  token: string,
  id: string,
  request: ReviewCommentResolveRequest,
): Promise<ReviewCommentResponse> {
  return send<ReviewCommentResponse>(REVIEW_COMMENT_WRITE_ENDPOINTS.resolve(id), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
