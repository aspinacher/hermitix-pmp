/**
 * chaos.api.ts —— 「混沌演练记录」接口客户端（FR-M20 / G95 前端切片）。
 *
 * 契约真源＝hermitix-orbit ChaosController：
 *   - GET /api/v1/testing/chaos/scenarios/{code}/runs → 200 {items:[{id,scenarioCode,state,injectionResult}], total}
 *     （空列表＝正常业务态 200，禁把 409 门禁口径误用于运行时 API）
 *
 * 权限口径（FR-M02）：查询需 chaos:read——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit ChaosController） */
export const CHAOS_ENDPOINTS = {
  runs: (code: string): string => `/api/v1/testing/chaos/scenarios/${encodeURIComponent(code)}/runs`,
} as const;

/** 演练行（id 为执行标识；state 为状态机 RUNNING→COMPLETED/ABORTED；injectionResult 为注入结果） */
export interface ChaosRunRow {
  readonly id: string;
  readonly scenarioCode: string;
  readonly state: string;
  readonly injectionResult: string | null;
}

export interface ChaosRunsResponse {
  readonly items: readonly ChaosRunRow[];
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

/** 拉取某场景演练记录（空列表＝正常业务态） */
export async function chaosRuns(token: string, code: string): Promise<ChaosRunsResponse> {
  return send<ChaosRunsResponse>(CHAOS_ENDPOINTS.runs(code), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
