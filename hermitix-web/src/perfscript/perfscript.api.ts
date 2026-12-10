/**
 * perfscript.api.ts —— 「性能脚本保存」接口客户端（FR-M15 / G110 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit PerformanceController：
 *   - POST /api/v1/testing/perf/scripts {code,name,dsl,valid}
 *     → 201 {code} / 409 {message:重复|校验失败} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：保存需 performance:write（性能演练留痕）——403 由后端统一拒绝，
 * 前端不本地补偿。valid 为 DSL 校验布尔（本页保存时由用户确认口径提交）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit PerformanceController） */
export const PERF_SCRIPT_ENDPOINTS = {
  save: '/api/v1/testing/perf/scripts',
} as const;

/** 保存请求体（code/name/dsl/valid 四字段——valid 为 DSL 校验布尔） */
export interface PerfScriptRequest {
  readonly code: string;
  readonly name: string;
  readonly dsl: string;
  readonly valid: boolean;
}

/** 保存响应 */
export interface PerfScriptResponse {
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

/** 保存性能脚本（201 返回脚本码；403/409 透出领域文案） */
export async function perfScriptSave(
  token: string,
  request: PerfScriptRequest,
): Promise<PerfScriptResponse> {
  return send<PerfScriptResponse>(PERF_SCRIPT_ENDPOINTS.save, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
