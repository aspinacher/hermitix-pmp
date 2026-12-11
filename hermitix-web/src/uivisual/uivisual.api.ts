/**
 * uivisual.api.ts —— 「UI 视觉基线比对」接口客户端（FR-M19 / G135 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit UiTestController：
 *   - POST /api/v1/testing/ui/cases/{code}/visual {breakpoint,checksum}
 *     → 200 {case,breakpoint,result} / 409 {message:对象不存在|基线不存在} / 403 {message:无权限}
 *   （result 为比对结果字符串——后端判定，前端只展示禁本地编造）
 *
 * 权限口径（FR-M02）：比对需 uitest:write——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit UiTestController） */
export const UI_VISUAL_ENDPOINTS = {
  visual: (code: string): string => `/api/v1/testing/ui/cases/${encodeURIComponent(code)}/visual`,
} as const;

/** 比对请求体（breakpoint 断点标识；checksum 基线校验和） */
export interface UiVisualRequest {
  readonly breakpoint: string;
  readonly checksum: string;
}

/** 比对响应（result 为后端判定结果字符串——前端只展示） */
export interface UiVisualResponse {
  readonly case_: string;
  readonly breakpoint: string;
  readonly result: string;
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

/** 执行视觉基线比对（200 返回后端判定结果；403/409 透出领域文案） */
export async function uiVisualCompare(
  token: string,
  code: string,
  request: UiVisualRequest,
): Promise<UiVisualResponse> {
  const data = await send<{ case: string; breakpoint: string; result: string }>(
    UI_VISUAL_ENDPOINTS.visual(code),
    {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
      body: JSON.stringify(request),
    },
  );
  return { case_: data.case, breakpoint: data.breakpoint, result: data.result };
}
