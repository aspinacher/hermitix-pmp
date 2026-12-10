/**
 * stubruleadd.api.ts —— 「挡板规则热加载」接口客户端（FR-M16 / G108 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit StubController：
 *   - POST /api/v1/release/stubs/{code}/rules [{id,txType,matchCondition,responseTemplate}...]
 *     → 200/201 / 409 {message:对象不存在} / 403 {message:无权限}
 *   （请求体为规则数组——热加载整组替换语义）
 *
 * 权限口径（FR-M02）：热加载需 stub:write（运行态变更留痕）——403 由后端统一拒绝，
 * 前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit StubController） */
export const STUB_RULE_ENDPOINTS = {
  hotLoad: (code: string): string => `/api/v1/release/stubs/${encodeURIComponent(code)}/rules`,
} as const;

/** 规则请求体（id/txType/matchCondition/responseTemplate 四字段） */
export interface StubRuleRequest {
  readonly id: string;
  readonly txType: string;
  readonly matchCondition: string;
  readonly responseTemplate: string;
}

/** 热加载响应（counts 为热加载后规则计数——后端契约） */
export interface StubRuleHotLoadResponse {
  readonly counts?: number;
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

/** 热加载某挡板规则组（403/409 透出领域文案） */
export async function stubRuleHotLoad(
  token: string,
  code: string,
  rules: readonly StubRuleRequest[],
): Promise<StubRuleHotLoadResponse> {
  return send<StubRuleHotLoadResponse>(STUB_RULE_ENDPOINTS.hotLoad(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(rules),
  });
}
