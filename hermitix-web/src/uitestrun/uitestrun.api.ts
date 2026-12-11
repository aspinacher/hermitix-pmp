/**
 * uitestrun.api.ts —— 「UI 测试执行登记」接口客户端（FR-M19 / G133 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit UiTestController：
 *   - POST /api/v1/testing/ui/cases/{code}/runs {id,driver,verdict,assertionDetail}
 *     → 201 {id,caseVersion,verdict} / 409 {message:对象不存在} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：登记执行需 uitest:write——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit UiTestController） */
export const UI_RUN_CREATE_ENDPOINTS = {
  run: (code: string): string => `/api/v1/testing/ui/cases/${encodeURIComponent(code)}/runs`,
} as const;

/** 登记请求体（id 执行标识；driver 驱动器；verdict 判定；assertionDetail 断言详情） */
export interface UiRunCreateRequest {
  readonly id: string;
  readonly driver: string;
  readonly verdict: string;
  readonly assertionDetail: string;
}

/** 登记响应（caseVersion 为执行时用例版本——后端服务端判定的快照版本） */
export interface UiRunCreateResponse {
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

/** 登记 UI 测试执行（201 返回用例版本与判定；403/409 透出领域文案） */
export async function uiRunCreate(
  token: string,
  code: string,
  request: UiRunCreateRequest,
): Promise<UiRunCreateResponse> {
  return send<UiRunCreateResponse>(UI_RUN_CREATE_ENDPOINTS.run(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
