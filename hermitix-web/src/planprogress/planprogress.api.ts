/**
 * planprogress.api.ts —— 「测试计划进度」接口客户端（FR-M09 计划进度 / G84 前端切片）。
 *
 * 契约真源＝hermitix-orbit TestPlanController：
 *   - GET /api/v1/testing/plans/{code}/progress
 *     → 200 {totalCases, executedCases, passed, failed, allExecuted}
 *     / 409 对象不存在透出领域文案 / 403 无权限
 *
 * 权限口径（FR-M02）：查看需 plan:read——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit TestPlanController） */
export const PLAN_PROGRESS_ENDPOINTS = {
  progress: (code: string): string => `/api/v1/testing/plans/${encodeURIComponent(code)}/progress`,
} as const;

/** 计划进度（allExecuted 为全部执行布尔标志） */
export interface PlanProgressResponse {
  readonly totalCases: number;
  readonly executedCases: number;
  readonly passed: number;
  readonly failed: number;
  readonly allExecuted: boolean;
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

/** 查询某计划执行进度（409＝计划不存在，透出领域文案） */
export async function planProgress(token: string, code: string): Promise<PlanProgressResponse> {
  return send<PlanProgressResponse>(PLAN_PROGRESS_ENDPOINTS.progress(code), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
