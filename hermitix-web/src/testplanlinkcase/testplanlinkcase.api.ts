/**
 * testplanlinkcase.api.ts —— 「计划关联用例」接口客户端（FR-M09 / G156 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit TestPlanController：
 *   - POST /api/v1/testing/plans/{code}/cases/{caseCode}
 *     → 201 {plan,case} / 409 {message:对象不存在|重复} / 403 {message:无权限}
 *
 * 权限口径（FR-M02 接口侧）：关联需 plan:write——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit TestPlanController） */
export const TEST_PLAN_LINK_CASE_ENDPOINTS = {
  attach: (code: string, caseCode: string): string =>
    `/api/v1/testing/plans/${encodeURIComponent(code)}/cases/${encodeURIComponent(caseCode)}`,
} as const;

/** 关联响应（plan/case 为两端回显） */
export interface TestPlanLinkCaseResponse {
  readonly plan: string;
  readonly case_: string;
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

/** 关联用例到测试计划（201 返回两端回显；403/409 透出领域文案） */
export async function testPlanLinkCase(
  token: string,
  code: string,
  caseCode: string,
): Promise<TestPlanLinkCaseResponse> {
  const data = await send<{ plan: string; case: string }>
    (TEST_PLAN_LINK_CASE_ENDPOINTS.attach(code, caseCode), {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  return { plan: data.plan, case_: data.case };
}
