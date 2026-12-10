/**
 * casediff.api.ts —— 「用例版本差异」接口客户端（FR-M10 版本对比 / G83 前端切片）。
 *
 * 契约真源＝hermitix-orbit CaseController：
 *   - GET /api/v1/testing/cases/{code}/versions/{from}/diff/{to}
 *     → 200 {added: <新增步骤数>, removed: <删除步骤数>}
 *     / 409 对象不存在透出领域文案 / 403 无权限
 *
 * 权限口径（FR-M02）：查看需 case:read——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CaseController） */
export const CASE_DIFF_ENDPOINTS = {
  diff: (code: string, from: number, to: number): string =>
    `/api/v1/testing/cases/${encodeURIComponent(code)}/versions/${from}/diff/${to}`,
} as const;

//** 版本差异（added/removed 为新增/删除步骤数） */
export interface CaseDiffResponse {
  readonly added: number;
  readonly removed: number;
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

//** 查询用例两版本步骤差异（409＝对象或版本不存在，透出领域文案） */
export async function caseDiff(token: string, code: string, from: number, to: number): Promise<CaseDiffResponse> {
  return send<CaseDiffResponse>(CASE_DIFF_ENDPOINTS.diff(code, from, to), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
