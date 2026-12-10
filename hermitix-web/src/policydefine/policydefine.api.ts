/**
 * policydefine.api.ts —— 「访问策略定义」接口客户端（FR-M04 / G106 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit AccessPolicyController：
 *   - POST /api/v1/access/policies
 *     {code,resourcePrefix,timeWindowStart,timeWindowEnd,ipPrefix,rateLimit,excludedRole,effect}
 *     → 201 {code} / 409 {message:对象不存在|重复|非法效果} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：定义需 accesspolicy:write——403 由后端统一拒绝，前端不本地补偿。
 * effect 由后端 Effect.valueOf 校验（非法值 409 领域文案）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit AccessPolicyController） */
export const POLICY_DEFINE_ENDPOINTS = {
  define: '/api/v1/access/policies',
} as const;

/** 定义请求体（八字段——timeWindow 为 HH:mm 窗口；rateLimit 限速；excludedRole 豁免角色） */
export interface PolicyDefineRequest {
  readonly code: string;
  readonly resourcePrefix: string;
  readonly timeWindowStart: string;
  readonly timeWindowEnd: string;
  readonly ipPrefix: string;
  readonly rateLimit: number;
  readonly excludedRole: string;
  readonly effect: string;
}

/** 定义响应 */
export interface PolicyDefineResponse {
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

/** 定义访问策略（201 返回策略码；403/409 透出领域文案） */
export async function policyDefine(
  token: string,
  request: PolicyDefineRequest,
): Promise<PolicyDefineResponse> {
  return send<PolicyDefineResponse>(POLICY_DEFINE_ENDPOINTS.define, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
