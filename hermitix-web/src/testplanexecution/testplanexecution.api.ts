/**
 * testplanexecution.api.ts —— 「计划执行登记」接口客户端（FR-M09 / G157 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit TestPlanController：
 *   - POST /api/v1/testing/plans/{code}/executions {id,caseCode,verdict,executor}
 *     → 201 {id,caseCode,verdict} / 409 {message:对象不存在|非法判定} / 403 {message:无权限}
 *   （verdict 为 ExecutionVerdict 枚举名：PASSED/FAILED/BLOCKED/SKIPPED）
 *
 * 权限口径（FR-M02 接口侧）：登记需 plan:write——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit TestPlanController） */
export const TEST_PLAN_EXECUTION_ENDPOINTS = {
  record: (code: string): string => `/api/v1/testing/plans/${encodeURIComponent(code)}/executions`,
} as const;

/** 登记请求体（id 执行标识；caseCode 用例码；verdict 枚举名；executor 执行人） */
export interface TestPlanExecutionRequest {
  readonly id: string;
  readonly caseCode: string;
  readonly verdict: string;
  readonly executor: string;
}

/** 登记响应（verdict 为后端 label） */
export interface TestPlanExecutionResponse {
  readonly id: string;
  readonly caseCode: string;
  readonly verdict: string;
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

/** 登记计划执行（201 返回判定 label；403/409 透出领域文案） */
export async function testPlanExecutionRecord(
  token: string,
  code: string,
  request: TestPlanExecutionRequest,
): Promise<TestPlanExecutionResponse> {
  return send<TestPlanExecutionResponse>(TEST_PLAN_EXECUTION_ENDPOINTS.record(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
