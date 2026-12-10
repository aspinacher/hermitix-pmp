/**
 * charters.api.ts —— 「立项单列表」接口客户端（FR-M06 / G54 前端切片）。
 *
 * 契约真源＝hermitix-orbit CharterController：
 *   - GET /api/v1/mgmt/charters → 200 {items:[{code,name,owner,status}], total}
 *     / 409 {message:立项单列表为空} / 403 {message:无权限}
 *
 * 口径：立项域为全局数据域（charterCode 即项目锚，无 projectCode 字段）。
 * 空态（409 数据未初始化）语义保留。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CharterController） */
export const CHARTER_ENDPOINTS = {
  list: '/api/v1/mgmt/charters',
} as const;

/** 立项单行（后端字段直映） */
export interface CharterRow {
  readonly code: string;
  readonly name: string;
  readonly owner: string;
  readonly status: string;
}

export interface CharterListResponse {
  readonly items: readonly CharterRow[];
  readonly total: number;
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

/** 拉取立项单列表（空态为 409 数据未初始化） */
export async function charterList(token: string): Promise<CharterListResponse> {
  return send<CharterListResponse>(CHARTER_ENDPOINTS.list, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
