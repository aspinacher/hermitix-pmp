/**
 * testplancomplete.api.ts —— 「计划完成」接口客户端（FR-M09 / G158 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit TestPlanController：
 *   - POST /api/v1/testing/plans/{code}/completion
 *     → 200 {code,status} / 409 {message:对象不存在|状态机拒绝} / 403 {message:无权限}
 *   （完成为关键状态变更——状态机拒绝由后端判定，无请求体）
 *
 * 权限口径（FR-M02 接口侧）：完成需 plan:write——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit TestPlanController） */
export const TEST_PLAN_COMPLETE_ENDPOINTS = {
  complete: (code: string): string => `/api/v1/testing/plans/${encodeURIComponent(code)}/completion`,
} as const;

/** 完成响应（status 为完成后状态 label） */
export interface TestPlanCompleteResponse {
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

/** 完成测试计划（200 返回完成后状态 label；403/409 透出领域文案） */
export async function testPlanComplete(token: string, code: string): Promise<TestPlanCompleteResponse> {
  return send<TestPlanCompleteResponse>(TEST_PLAN_COMPLETE_ENDPOINTS.complete(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
  });
}
