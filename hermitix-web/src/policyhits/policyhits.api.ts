/**
 * policyhits.api.ts —— 「策略命中记录」接口客户端（FR-M04 访问策略 / G97 前端切片）。
 *
 * 契约真源＝hermitix-orbit AccessPolicyController：
 *   - GET /api/v1/access/policies/{code}/hits → 200 {items:[{id,policyCode,user,ip,effect}], total}
 *     （空列表＝正常业务态 200，禁把 409 门禁口径误用于运行时 API）
 *
 * 权限口径（FR-M02）：查看需 accesspolicy:read——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit AccessPolicyController） */
export const POLICY_HIT_ENDPOINTS = {
  hits: (code: string): string => `/api/v1/access/policies/${encodeURIComponent(code)}/hits`,
} as const;

/** 命中行（id 为命中标识；effect 为判定效果；评估会记命中） */
export interface PolicyHitRow {
  readonly id: string;
  readonly policyCode: string;
  readonly user: string;
  readonly ip: string;
  readonly effect: string;
}

export interface PolicyHitsResponse {
  readonly items: readonly PolicyHitRow[];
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

/** 拉取某策略命中记录（空列表＝正常业务态） */
export async function policyHits(token: string, code: string): Promise<PolicyHitsResponse> {
  return send<PolicyHitsResponse>(POLICY_HIT_ENDPOINTS.hits(code), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
