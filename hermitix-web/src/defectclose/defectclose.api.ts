/**
 * defectclose.api.ts —— 「缺陷关闭」接口客户端（FR-M13 / G151 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit DefectController：
 *   - POST /api/v1/testing/defects/{code}/closure {verifyNote?}
 *     → 200 {…row…} / 409 {message:对象不存在|状态机拒绝} / 403 {message:无权限}
 *   （verifyNote 可省略——后端 null 兜底；关闭为关键状态变更，状态机拒绝由后端判定）
 *
 * 权限口径（FR-M02 接口侧）：关闭需 defect:write——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit DefectController） */
export const DEFECT_CLOSE_ENDPOINTS = {
  close: (code: string): string => `/api/v1/testing/defects/${encodeURIComponent(code)}/closure`,
} as const;

/** 关闭请求体（verifyNote 验证说明可省略——后端 null 兜底） */
export interface DefectCloseRequest {
  readonly verifyNote: string;
}

/** 关闭响应（后端 row 投影——severity/code/status 等以后端返字段为准） */
export interface DefectCloseResponse {
  readonly code: string;
  readonly title: string;
  readonly severity: string;
  readonly status: string;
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

/** 关闭缺陷（200 返回后端 row 投影；403/409 透出领域文案） */
export async function defectClose(
  token: string,
  code: string,
  request: DefectCloseRequest,
): Promise<DefectCloseResponse> {
  return send<DefectCloseResponse>(DEFECT_CLOSE_ENDPOINTS.close(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
