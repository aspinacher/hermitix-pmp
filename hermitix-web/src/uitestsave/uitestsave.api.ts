/**
 * uitestsave.api.ts —— 「UI 测试用例保存」接口客户端（FR-M19 / G134 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit UiTestController：
 *   - POST /api/v1/testing/ui/cases {code,driver,script}
 *     → 201 {code,version} / 409 {message:对象不存在|重复} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：保存用例需 uitest:write（用例与基线留痕）——403 由后端统一拒绝，
 * 前端不本地补偿。返 version 由后端分配（前端禁本地生成版本号猜测）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit UiTestController） */
export const UI_CASE_SAVE_ENDPOINTS = {
  save: '/api/v1/testing/ui/cases',
} as const;

/** 保存请求体（code/driver/script 三字段） */
export interface UiCaseSaveRequest {
  readonly code: string;
  readonly driver: string;
  readonly script: string;
}

/** 保存响应（version 为后端分配版本号） */
export interface UiCaseSaveResponse {
  readonly code: string;
  readonly version: number;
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

/** 保存 UI 测试用例（201 返回后端分配版本；403/409 透出领域文案） */
export async function uiCaseSave(
  token: string,
  request: UiCaseSaveRequest,
): Promise<UiCaseSaveResponse> {
  return send<UiCaseSaveResponse>(UI_CASE_SAVE_ENDPOINTS.save, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
