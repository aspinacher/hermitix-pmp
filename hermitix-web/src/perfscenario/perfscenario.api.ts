/**
 * perfscenario.api.ts —— 「性能场景创建」接口客户端（FR-M15 / G111 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit PerformanceController：
 *   - POST /api/v1/testing/perf/scenarios {code,name,scriptCode,threadCount,durationSeconds}
 *     → 201 {code} / 409 {message:重复|脚本不存在} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：创建需 performance:write（性能演练留痕）——403 由后端统一拒绝，
 * 前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit PerformanceController） */
export const PERF_SCENARIO_ENDPOINTS = {
  create: '/api/v1/testing/perf/scenarios',
} as const;

/** 创建请求体（code/name/scriptCode/threadCount/durationSeconds 五字段） */
export interface PerfScenarioRequest {
  readonly code: string;
  readonly name: string;
  readonly scriptCode: string;
  readonly threadCount: number;
  readonly durationSeconds: number;
}

/** 创建响应 */
export interface PerfScenarioResponse {
  readonly code: string;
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

/** 创建性能场景（201 返回场景码；403/409 透出领域文案） */
export async function perfScenarioCreate(
  token: string,
  request: PerfScenarioRequest,
): Promise<PerfScenarioResponse> {
  return send<PerfScenarioResponse>(PERF_SCENARIO_ENDPOINTS.create, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
