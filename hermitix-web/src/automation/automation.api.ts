/**
 * automation.api.ts —— 「自动化规格版本」接口客户端（FR-M21 / G50 前端切片）。
 *
 * 契约真源＝hermitix-orbit AutomationController：
 *   - POST /api/v1/testing/automation/specs → 201 {code,version}
 *     / 409 {message:对象不存在|缺少项目空间归属} / 403 {message:无权限}
 *   - GET  /api/v1/testing/automation/specs/{code}/versions → 200 {code,version,framework}
 *     / 409 {message:对象不存在} / 403 {message:无权限}
 *
 * 归属口径（FR-M27，后端已落地）：SpecVersion 带 projectCode（规格级归属——
 * 同 code 所有版本同项目）；登记必须显式 projectCode（缺→409 领域守卫）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit AutomationController） */
export const AUTOMATION_ENDPOINTS = {
  specs: '/api/v1/testing/automation/specs',
  specVersions: (code: string): string => `/api/v1/testing/automation/specs/${encodeURIComponent(code)}/versions`,
} as const;

/** 登记响应（版本自增） */
export interface SpecSaveResponse {
  readonly code: string;
  readonly version: number;
}

/** 规格版本反查响应 */
export interface SpecVersionResponse {
  readonly code: string;
  readonly version: number;
  readonly framework: string;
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

/** 登记脚本规格（版本 append-only 自增；projectCode 必填——缺→409 领域守卫） */
export async function saveSpec(
  token: string,
  code: string,
  framework: string,
  script: string,
  projectCode: string,
): Promise<SpecSaveResponse> {
  return send<SpecSaveResponse>(AUTOMATION_ENDPOINTS.specs, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify({ code, framework, script, projectCode }),
  });
}

/** 反查规格版本（缺省最新版） */
export async function specVersion(token: string, code: string): Promise<SpecVersionResponse> {
  return send<SpecVersionResponse>(AUTOMATION_ENDPOINTS.specVersions(code), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
