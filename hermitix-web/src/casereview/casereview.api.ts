/**
 * casereview.api.ts —— 「用例评审状态」接口客户端（FR-M10 用例评审 / G89 前端切片）。
 *
 * 契约真源＝hermitix-orbit CaseReviewController：
 *   - GET /api/v1/testing/cases/{code}/review → 200 {case, status, comment}
 *     （无评审记录时返回 DRAFT 草稿态 200——正常业务态；403 无权限）
 *
 * 权限口径（FR-M02）：查看需 casereview:read——403 由后端统一拒绝，前端不本地补偿。
 * 提交/导入需 casereview:write；通过/驳回需 casereview:decide（关键决策独立授权）
 * ——本页只读，不触发写操作。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CaseReviewController） */
export const CASE_REVIEW_ENDPOINTS = {
  review: (code: string): string => `/api/v1/testing/cases/${encodeURIComponent(code)}/review`,
} as const;

/** 评审状态响应（status 为后端 label；comment 为评审意见，可为空串） */
export interface CaseReviewResponse {
  readonly case: string;
  readonly status: string;
  readonly comment: string;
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

/** 查询某用例评审状态（无记录＝DRAFT 草稿态） */
export async function caseReview(token: string, code: string): Promise<CaseReviewResponse> {
  return send<CaseReviewResponse>(CASE_REVIEW_ENDPOINTS.review(code), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
