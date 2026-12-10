/**
 * chaoscreate.api.ts —— 「混沌场景创建」接口客户端（FR-M20 / G105 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit ChaosController：
 *   - POST /api/v1/testing/chaos/scenarios
 *     {code,name,faultTemplate,steadyStateMetric,hypothesis,targetNodes,abortCondition}
 *     → 201 {code,template} / 409 {message:对象不存在|重复} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：创建需 chaos:write（高危写）——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit ChaosController） */
export const CHAOS_CREATE_ENDPOINTS = {
  create: '/api/v1/testing/chaos/scenarios',
} as const;

/** 创建请求体（七字段——faultTemplate 故障模板；hypothesis 稳态假设；abortCondition 中止条件） */
export interface ChaosCreateRequest {
  readonly code: string;
  readonly name: string;
  readonly faultTemplate: string;
  readonly steadyStateMetric: string;
  readonly hypothesis: string;
  readonly targetNodes: readonly string[];
  readonly abortCondition: string;
}

/** 创建响应（template 为故障模板回显） */
export interface ChaosCreateResponse {
  readonly code: string;
  readonly template: string;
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

/** 创建混沌场景（201 返回故障模板；403/409 透出领域文案） */
export async function chaosCreate(
  token: string,
  request: ChaosCreateRequest,
): Promise<ChaosCreateResponse> {
  return send<ChaosCreateResponse>(CHAOS_CREATE_ENDPOINTS.create, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
