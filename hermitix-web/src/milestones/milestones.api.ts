/**
 * milestones.api.ts —— 「里程碑查询」接口客户端（FR-M06 里程碑 / G76 前端切片）。
 *
 * 契约真源＝hermitix-orbit CharterController：
 *   - GET /api/v1/mgmt/charters/{code}/milestones → 200 {items:[{code,name,amount}], total}
 *     （409 对象不存在透出领域文案；403 无权限）
 *
 * 权限口径（FR-M02）：查询需 charter:read——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CharterController） */
export const MILESTONE_ENDPOINTS = {
  list: (code: string): string => `/api/v1/mgmt/charters/${encodeURIComponent(code)}/milestones`,
} as const;

/** 里程碑行（code 为里程碑码；amount 为金额） */
export interface MilestoneRow {
  readonly code: string;
  readonly name: string;
  readonly amount: number;
}

export interface MilestoneListResponse {
  readonly items: readonly MilestoneRow[];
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

/** 拉取某立项单里程碑列表（409＝立项单不存在，透出领域文案） */
export async function milestoneList(token: string, code: string): Promise<MilestoneListResponse> {
  return send<MilestoneListResponse>(MILESTONE_ENDPOINTS.list(code), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
