/**
 * securityrun.api.ts —— 「安全测试执行登记」接口客户端（FR-M22 / G136 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit SecurityTestController：
 *   - POST /api/v1/testing/security/cases/{code}/runs {id,carrier,verdict,finding}
 *     → 201 {id,caseVersion,verdict} / 409 {message:对象不存在} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：登记执行需 security:write（安全证据留痕）——403 由后端统一拒绝，
 * 前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit SecurityTestController） */
export const SECURITY_RUN_CREATE_ENDPOINTS = {
  run: (code: string): string => `/api/v1/testing/security/cases/${encodeURIComponent(code)}/runs`,
} as const;

/** 登记请求体（id 执行标识；carrier 载体；verdict 判定；finding 发现） */
export interface SecurityRunCreateRequest {
  readonly id: string;
  readonly carrier: string;
  readonly verdict: string;
  readonly finding: string;
}

/** 登记响应（caseVersion 为执行时安全用例版本——后端服务端判定的快照版本） */
export interface SecurityRunCreateResponse {
  readonly id: string;
  readonly caseVersion: number;
  readonly verdict: string;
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

/** 登记安全测试执行（201 返回用例版本与判定；403/409 透出领域文案） */
export async function securityRunCreate(
  token: string,
  code: string,
  request: SecurityRunCreateRequest,
): Promise<SecurityRunCreateResponse> {
  return send<SecurityRunCreateResponse>(SECURITY_RUN_CREATE_ENDPOINTS.run(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
