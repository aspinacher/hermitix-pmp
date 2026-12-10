/**
 * requirementcreate.api.ts —— 「需求创建」接口客户端（FR-M12 / G101 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit MgmtController：
 *   - POST /api/v1/mgmt/requirements {code,title,level,proposer}
 *     → 201 {code,status} / 409 {message:重复} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：创建需 requirement:write——403 由后端统一拒绝，前端不本地补偿。
 * level 合法值（RequirementLevel）由后端 valueOf 校验，非法值 409 透出领域文案。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit MgmtController） */
export const REQUIREMENT_CREATE_ENDPOINTS = {
  create: '/api/v1/mgmt/requirements',
} as const;

/** 创建请求体（code/title/level/proposer 四字段——level 为 RequirementLevel 名） */
export interface RequirementCreateRequest {
  readonly code: string;
  readonly title: string;
  readonly level: string;
  readonly proposer: string;
}

/** 创建响应（status 为初始状态 label） */
export interface RequirementCreateResponse {
  readonly code: string;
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

/** 创建需求（201 返回初始状态；403/409 透出领域文案） */
export async function requirementCreate(
  token: string,
  request: RequirementCreateRequest,
): Promise<RequirementCreateResponse> {
  return send<RequirementCreateResponse>(REQUIREMENT_CREATE_ENDPOINTS.create, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
