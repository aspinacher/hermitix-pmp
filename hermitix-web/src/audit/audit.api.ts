/**
 * audit.api.ts —— 「审计日志」接口客户端（FR-M03 / G53 前端切片）。
 *
 * 契约真源＝hermitix-orbit AuditController：
 *   - GET /api/v1/mgmt/audit → 200 {items:[{id,operator,objectType,objectCode,before,after}], total}
 *     （空列表＝正常业务态 200，禁把 409 门禁口径误用于运行时 API）
 *
 * 权限口径（FR-M03）：审计含高敏数据，查询需 audit:read——403 由后端统一拒绝，
 * 前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit AuditController） */
export const AUDIT_ENDPOINTS = {
  list: '/api/v1/mgmt/audit',
} as const;

/** 审计行（后端字段直映；before/after 为前后值快照，可为空） */
export interface AuditRow {
  readonly id: string;
  readonly operator: string;
  readonly objectType: string;
  readonly objectCode: string;
  readonly before: string | null;
  readonly after: string | null;
}

export interface AuditListResponse {
  readonly items: readonly AuditRow[];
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

/** 拉取审计列表（空列表＝正常业务态） */
export async function auditList(token: string): Promise<AuditListResponse> {
  return send<AuditListResponse>(AUDIT_ENDPOINTS.list, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
