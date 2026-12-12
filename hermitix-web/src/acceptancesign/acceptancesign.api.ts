/**
 * acceptancesign.api.ts —— 「验收签署」接口客户端（FR-M15 / G179 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit ReleaseController：
 *   - POST /api/v1/release/acceptances/{code}/signs {requirementCode,verdict,signer}
 *     → 200 {acceptance,requirement} / 409 {message:对象不存在|非法判定} / 403 {message:无权限}
 *   （verdict 为 SignVerdict 枚举名：PENDING/ACCEPTED/RETURNED——后端 valueOf 校验非法值 409）
 *
 * 权限口径（FR-M02 接口侧＋发布域按项目维度判定）：签署需 release:write（后端按
 * 验收单解析项目码参与判定）——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit ReleaseController） */
export const ACCEPTANCE_SIGN_ENDPOINTS = {
  sign: (code: string): string => `/api/v1/release/acceptances/${encodeURIComponent(code)}/signs`,
} as const;

/** 签署请求体（requirementCode 需求码；verdict SignVerdict 枚举名；signer 签署人） */
export interface AcceptanceSignRequest {
  readonly requirementCode: string;
  readonly verdict: string;
  readonly signer: string;
}

/** 签署响应（acceptance 验收单码；requirement 需求码——两端回显） */
export interface AcceptanceSignResponse {
  readonly acceptance: string;
  readonly requirement: string;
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

/**
 * 签署验收需求（200 返回两端回显；403/409 透出领域文案）。
 * verdict 为 SignVerdict 枚举名（PENDING/ACCEPTED/RETURNED）——非法值由后端 valueOf 拒绝。
 */
export async function acceptanceSign(
  token: string,
  code: string,
  request: AcceptanceSignRequest,
): Promise<AcceptanceSignResponse> {
  return send<AcceptanceSignResponse>(ACCEPTANCE_SIGN_ENDPOINTS.sign(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
