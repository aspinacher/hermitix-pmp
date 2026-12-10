/**
 * requirements.api.ts —— 「需求列表」接口客户端（FR-M06 / G55 前端切片）。
 *
 * 契约真源＝hermitix-orbit MgmtController：
 *   - GET /api/v1/mgmt/requirements → 200 {items:[{code,title,level,status,proposer,referenced}], total}
 *     （空列表＝正常业务态 200，禁把 409 门禁口径误用于运行时 API）
 *
 * 权限口径（FR-M02）：查询需 requirement:read——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit MgmtController） */
export const REQUIREMENT_ENDPOINTS = {
  list: '/api/v1/mgmt/requirements',
} as const;

/** 需求行（后端字段直映；level/status 为后端 label） */
export interface RequirementRow {
  readonly code: string;
  readonly title: string;
  readonly level: string;
  readonly status: string;
  readonly proposer: string | null;
  readonly referenced: boolean;
}

export interface RequirementListResponse {
  readonly items: readonly RequirementRow[];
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

/** 拉取需求列表（空列表＝正常业务态） */
export async function requirementList(token: string): Promise<RequirementListResponse> {
  return send<RequirementListResponse>(REQUIREMENT_ENDPOINTS.list, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
