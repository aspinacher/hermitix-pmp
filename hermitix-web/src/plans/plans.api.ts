/**
 * plans.api.ts —— 「测试计划列表」接口客户端（FR-M09 / G49 前端切片）。
 *
 * 契约真源＝hermitix-orbit TestPlanController：
 *   - GET /api/v1/testing/plans → 200 {items:[{code,name,owner,projectCode,status}], total}
 *     / 409 {message:计划列表为空} / 403 {message:无权限}
 *
 * 读裁剪口径（FR-M19＋FR-M27，后端已落地）：列表按调用者可见项目返回——
 * 前端不做二次过滤，也不对 403 做本地补偿（禁自行过滤与计数补偿）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit TestPlanController） */
export const PLAN_ENDPOINTS = {
  list: '/api/v1/testing/plans',
} as const;

/** 计划行（后端字段直映；projectCode 为读裁剪依据，后端恒透出） */
export interface PlanRow {
  readonly code: string;
  readonly name: string;
  readonly owner: string;
  readonly projectCode: string | null;
  readonly status: string;
}

export interface PlanListResponse {
  readonly items: readonly PlanRow[];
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

/** 拉取计划列表（后端已按调用者可见项目裁剪；空态为 409 数据未初始化） */
export async function planList(token: string): Promise<PlanListResponse> {
  return send<PlanListResponse>(PLAN_ENDPOINTS.list, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
