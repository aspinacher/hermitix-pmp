/**
 * stakeholders.api.ts —— 「干系人查询」接口客户端（FR-M06 干系人 / G85 前端切片）。
 *
 * 契约真源＝hermitix-orbit CharterController：
 *   - GET /api/v1/mgmt/charters/{code}/stakeholders
 *     → 200 {items:[{id,name,role,influence,notifyEnabled,referenced}], total}
 *     （空列表＝正常业务态 200；403 无权限）
 *
 * 权限口径（FR-M02）：查看需 charter:read——403 由后端统一拒绝，前端不本地补偿。
 * 新增需 charter:write（本页只读，不触发写操作）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CharterController） */
export const STAKEHOLDER_ENDPOINTS = {
  list: (code: string): string => `/api/v1/mgmt/charters/${encodeURIComponent(code)}/stakeholders`,
} as const;

//** 干系人行（influence 为影响力 label；notifyEnabled 为通知开关布尔） */
export interface StakeholderRow {
  readonly id: string;
  readonly name: string;
  readonly role: string;
  readonly influence: string;
  readonly notifyEnabled: boolean;
  readonly referenced: boolean;
}

export interface StakeholderListResponse {
  readonly items: readonly StakeholderRow[];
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

/** 拉取某立项单干系人列表（空列表＝正常业务态） */
export async function stakeholderList(token: string, code: string): Promise<StakeholderListResponse> {
  return send<StakeholderListResponse>(STAKEHOLDER_ENDPOINTS.list(code), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
