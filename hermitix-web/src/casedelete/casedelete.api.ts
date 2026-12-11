/**
 * casedelete.api.ts —— 「测试用例删除」接口客户端（FR-M10 / G142 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit CaseController：
 *   - POST /api/v1/testing/cases/{code}/deletion
 *     → 204 无响应体 / 409 {message:对象不存在|已引用禁删} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：删除需 case:write——403 由后端统一拒绝，前端不本地补偿。
 * 204 无响应体＝成功契约（禁误判为失败）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CaseController） */
export const CASE_DELETE_ENDPOINTS = {
  delete: (code: string): string => `/api/v1/testing/cases/${encodeURIComponent(code)}/deletion`,
} as const;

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

/**
 * 删除测试用例（204＝成功无响应体；403/409 透出领域文案）。
 * 204 No Content 是成功契约——fetch 正常返回，response.ok 为 true。
 */
export async function caseDelete(token: string, code: string): Promise<void> {
  let response: Response;
  try {
    response = await fetch(CASE_DELETE_ENDPOINTS.delete(code), {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  } catch (error) {
    throw new AuthNetworkError('无法连接后端服务，请确认后端已启动', error);
  }
  if (!response.ok) {
    throw new AuthError(await readErrorMessage(response, '请求失败，请稍后重试'), response.status);
  }
  // 204 成功无响应体——不解析 JSON
}
