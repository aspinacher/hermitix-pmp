/**
 * riskregister.api.ts —— 「风险登记」接口客户端（FR-M26 / G104 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit RiskController：
 *   - POST /api/v1/mgmt/risks {code,title,level,projectCode}
 *     → 201 {code,state} / 409 {message:对象不存在|重复|…} （后端无独立功能权限判定——
 *     身份认证必填；领域守卫 409 兜底）
 *
 * 归属口径（FR-M27）：projectCode 可为 null（全局风险）——由后端条目裁剪与登记留痕处理。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit RiskController） */
export const RISK_REGISTER_ENDPOINTS = {
  register: '/api/v1/mgmt/risks',
} as const;

/** 登记请求体（code/title/level/projectCode 四字段——projectCode 可空＝全局风险） */
export interface RiskRegisterRequest {
  readonly code: string;
  readonly title: string;
  readonly level: string;
  readonly projectCode: string;
}

/** 登记响应（state 为初始状态） */
export interface RiskRegisterResponse {
  readonly code: string;
  readonly state: string;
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

/** 登记风险（201 返回初始状态；409 透出领域文案） */
export async function riskRegister(
  token: string,
  request: RiskRegisterRequest,
): Promise<RiskRegisterResponse> {
  return send<RiskRegisterResponse>(RISK_REGISTER_ENDPOINTS.register, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
