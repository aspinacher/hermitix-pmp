/**
 * trace.api.ts —— 「追溯矩阵」接口客户端（FR-M20 追溯 / G70 前端切片）。
 *
 * 契约真源＝hermitix-orbit TraceController：
 *   - GET /api/v1/mgmt/trace/matrix → 200 {items:[{requirement,referencedBy,baselines}], consistent}
 *     / 409 {message:追溯矩阵为空} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：查询需 trace:read——403 由后端统一拒绝，前端不本地补偿。
 * 空态（409 数据未初始化）语义保留（矩阵空＝拆分级联失效）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit TraceController） */
export const TRACE_ENDPOINTS = {
  matrix: '/api/v1/mgmt/trace/matrix',
} as const;

/** 矩阵行（requirement 为需求码；referencedBy 为引用方清单；baselines 为基线清单） */
export interface TraceMatrixRow {
  readonly requirement: string;
  readonly referencedBy: readonly string[];
  readonly baselines: readonly string[];
}

export interface TraceMatrixResponse {
  readonly items: readonly TraceMatrixRow[];
  readonly consistent: boolean;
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

/** 拉取追溯矩阵（空态为 409 数据未初始化；consistent 为一致性标志） */
export async function traceMatrix(token: string): Promise<TraceMatrixResponse> {
  return send<TraceMatrixResponse>(TRACE_ENDPOINTS.matrix, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
