/**
 * releasesheetattach.api.ts —— 「发布清单挂接」接口客户端（FR-M15 / G175 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit ReleaseController：
 *   - POST /api/v1/release/orders/{code}/sheets <string[]>
 *     → 201 {releaseCode} / 409 {message:对象不存在} / 403 {message:无权限}
 *   （请求体为 JSON 字符串数组（检查项码列表），非对象包装——契约真源 List<String>，
 *     前端禁包成 {itemCodes:[...]}）
 *
 * 权限口径（FR-M02 接口侧＋发布域按项目维度判定）：挂接需 release:write（后端按
 * 发布单解析项目码参与判定）——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit ReleaseController） */
export const RELEASE_SHEET_ENDPOINTS = {
  attach: (code: string): string => `/api/v1/release/orders/${encodeURIComponent(code)}/sheets`,
} as const;

/** 挂接响应（releaseCode 发布单码回显） */
export interface ReleaseSheetAttachResponse {
  readonly releaseCode: string;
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
 * 挂接发布清单（请求体为检查项码字符串数组——契约真源 List<String>）。
 * 检查项存在性由后端判定（409 领域文案）——前端不本地校验。
 */
export async function releaseSheetAttach(
  token: string,
  code: string,
  itemCodes: readonly string[],
): Promise<ReleaseSheetAttachResponse> {
  return send<ReleaseSheetAttachResponse>(RELEASE_SHEET_ENDPOINTS.attach(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(itemCodes),
  });
}
