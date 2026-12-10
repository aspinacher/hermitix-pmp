/**
 * stub.api.ts —— 「挡板匹配规则」接口客户端（FR-M16 挡板联调 / G97 前端切片）。
 *
 * 契约真源＝hermitix-orbit StubController：
 *   - GET /api/v1/release/stubs/{code}/rules → 200 {items:[{id,txType,matchCondition,responseTemplate}], total}
 *     （空列表＝正常业务态 200；409 挡板不存在透出领域文案）
 *
 * 权限口径（FR-M02）：查看需 stub:read——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit StubController） */
export const STUB_ENDPOINTS = {
  rules: (code: string): string => `/api/v1/release/stubs/${encodeURIComponent(code)}/rules`,
} as const;

/** 规则行（id 为规则标识；txType 为交易类型；matchCondition 为匹配条件；responseTemplate 为响应模板） */
export interface StubRuleRow {
  readonly id: string;
  readonly txType: string;
  readonly matchCondition: string;
  readonly responseTemplate: string;
}

export interface StubRulesResponse {
  readonly items: readonly StubRuleRow[];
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

/** 拉取某挡板匹配规则列表（409＝挡板不存在，透出领域文案） */
export async function stubRules(token: string, code: string): Promise<StubRulesResponse> {
  return send<StubRulesResponse>(STUB_ENDPOINTS.rules(code), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
