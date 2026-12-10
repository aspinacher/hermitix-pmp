/**
 * performance.api.ts —— 「性能执行记录」接口客户端（FR-M15 性能演练 / G88 前端切片）。
 *
 * 契约真源＝hermitix-orbit PerformanceController：
 *   - GET /api/v1/testing/perf/scenarios/{code}/runs → 200 {items:[{id,trigger}], total}
 *     （响应为明细行但行内仅 id/trigger 两字段——投影极简，其余字段待后端扩展诚实登记）
 *
 * 权限口径（FR-M02）：查看需 performance:read——403 由后端统一拒绝，前端不本地补偿。
 * 发起执行/监控/报告需 performance:write（本页只读，不触发写操作）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit PerformanceController） */
export const PERFORMANCE_ENDPOINTS = {
  runs: (code: string): string => `/api/v1/testing/perf/scenarios/${encodeURIComponent(code)}/runs`,
} as const;

/** 执行行（id 为执行标识；trigger 为触发方式） */
export interface PerfRunRow {
  readonly id: string;
  readonly trigger: string;
}

export interface PerfRunsResponse {
  readonly items: readonly PerfRunRow[];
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

/** 拉取某场景性能执行记录（空列表＝正常业务态） */
export async function perfRuns(token: string, code: string): Promise<PerfRunsResponse> {
  return send<PerfRunsResponse>(PERFORMANCE_ENDPOINTS.runs(code), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
