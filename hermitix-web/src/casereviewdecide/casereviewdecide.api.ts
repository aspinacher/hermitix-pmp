/**
 * casereviewdecide.api.ts —— 「用例评审」接口客户端（FR-M10 / G143 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit CaseReviewController：
 *   - POST /api/v1/testing/case-reviews/cases/{code}/review-submission
 *   - POST /api/v1/testing/case-reviews/cases/{code}/review-pass
 *   - POST /api/v1/testing/case-reviews/cases/{code}/review-rejection {comment}
 *     → 200 {case,status} / 409 {message:对象不存在|状态机拒绝} / 403 {message:无权限}
 *
 * 权限口径（FR-M02 接口侧＋FR-M10）：
 *   - 提交评审需 casereview:write；
 *   - **通过/驳回需 casereview:decide（关键决策独立授权，同 review:decide 口径）**——
 *     403 由后端统一拒绝，前端不本地补偿。
 *   - 驳回 comment 由后端领域守卫校验（空意见拒绝）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CaseReviewController） */
export const CASE_REVIEW_DECIDE_ENDPOINTS = {
  submit: (code: string): string =>
    `/api/v1/testing/case-reviews/cases/${encodeURIComponent(code)}/review-submission`,
  pass: (code: string): string =>
    `/api/v1/testing/case-reviews/cases/${encodeURIComponent(code)}/review-pass`,
  reject: (code: string): string =>
    `/api/v1/testing/case-reviews/cases/${encodeURIComponent(code)}/review-rejection`,
} as const;

/** 驳回请求体（comment 驳回意见——后端领域守卫拒绝空意见） */
export interface CaseReviewDecideRejectRequest {
  readonly comment: string;
}

/** 评审响应（status 为评审状态 label——后端状态机判定） */
export interface CaseReviewDecideResponse {
  readonly case_: string;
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

/** 提交用例评审（需 casereview:write；200 返回评审状态 label） */
export async function caseReviewDecideSubmit(
  token: string,
  code: string,
): Promise<CaseReviewDecideResponse> {
  const data = await send<{ case: string; status: string }>(
    CASE_REVIEW_DECIDE_ENDPOINTS.submit(code),
    { method: 'POST', headers: { Authorization: `Bearer ${token}` } },
  );
  return { case_: data.case, status: data.status };
}

/** 通过用例评审（需 **casereview:decide** 关键决策独立授权；200 返回评审状态 label） */
export async function caseReviewDecidePass(
  token: string,
  code: string,
): Promise<CaseReviewDecideResponse> {
  const data = await send<{ case: string; status: string }>(
    CASE_REVIEW_DECIDE_ENDPOINTS.pass(code),
    { method: 'POST', headers: { Authorization: `Bearer ${token}` } },
  );
  return { case_: data.case, status: data.status };
}

/** 驳回用例评审（需 casereview:decide；comment 必填——后端领域守卫拒绝空意见） */
export async function caseReviewDecideReject(
  token: string,
  code: string,
  request: CaseReviewDecideRejectRequest,
): Promise<CaseReviewDecideResponse> {
  const data = await send<{ case: string; status: string }>(
    CASE_REVIEW_DECIDE_ENDPOINTS.reject(code),
    {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
      body: JSON.stringify(request),
    },
  );
  return { case_: data.case, status: data.status };
}
