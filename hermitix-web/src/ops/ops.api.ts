/**
 * ops.api.ts —— 「值班事件」接口客户端（FR-M17 / G60 前端切片）。
 *
 * 契约真源＝hermitix-orbit OpsController：
 *   - GET /api/v1/mgmt/ops/incidents → 200 {items:[{code,summary,level,state,assignee}], total}
 *     / 409 {message:值班事件为空} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：查询需 ops:read；操作留痕由后端实现（FR-M17）——
 * 403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit OpsController） */
export const OPS_ENDPOINTS = {
  incidents: '/api/v1/mgmt/ops/incidents',
} as const;

/** 值班事件行（后端字段直映；assignee 为指派人，未指派为空串） */
export interface IncidentRow {
  readonly code: string;
  readonly summary: string;
  readonly level: string;
  readonly state: string;
  readonly assignee: string;
}

export interface IncidentListResponse {
  readonly items: readonly IncidentRow[];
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

/** 拉取值班事件列表（空态为 409 数据未初始化） */
export async function incidentList(token: string): Promise<IncidentListResponse> {
  return send<IncidentListResponse>(OPS_ENDPOINTS.incidents, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
