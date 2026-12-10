/**
 * reviewcomments.api.ts —— 「评审评论」接口客户端（FR-M06 评审 / G79 前端切片）。
 *
 * 契约真源＝hermitix-orbit ReviewController：
 *   - GET /api/v1/mgmt/reviews/{code}/comments → 200 {items:[{id,author,content,resolved}], total}
 *     （空列表＝正常业务态 200；403 无权限）
 *
 * 权限口径（FR-M02）：查看需 review:read——403 由后端统一拒绝，前端不本地补偿。
 * 新增与解决需 review:write（本页只读，不触发写操作）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit ReviewController） */
export const REVIEW_COMMENT_ENDPOINTS = {
  list: (code: string): string => `/api/v1/mgmt/reviews/${encodeURIComponent(code)}/comments`,
} as const;

/** 评论行（id 为评论标识；resolved 为已解决布尔） */
export interface ReviewCommentRow {
  readonly id: string;
  readonly author: string;
  readonly content: string;
  readonly resolved: boolean;
}

export interface ReviewCommentListResponse {
  readonly items: readonly ReviewCommentRow[];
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

/** 拉取某评审单评论列表（空列表＝正常业务态） */
export async function reviewCommentList(token: string, code: string): Promise<ReviewCommentListResponse> {
  return send<ReviewCommentListResponse>(REVIEW_COMMENT_ENDPOINTS.list(code), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
