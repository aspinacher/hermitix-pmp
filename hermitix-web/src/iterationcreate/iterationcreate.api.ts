/**
 * iterationcreate.api.ts —— 「迭代创建」接口客户端（FR-M08 / G129 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit CollaborationController：
 *   - POST /api/v1/mgmt/collab/iterations {code,name}
 *     → 201 {code,stage} / 409 {message:对象不存在|重复} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：创建需 collab:write——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CollaborationController） */
export const ITERATION_CREATE_ENDPOINTS = {
  create: '/api/v1/mgmt/collab/iterations',
} as const;

/** 创建请求体（code/name 两字段） */
export interface IterationCreateRequest {
  readonly code: string;
  readonly name: string;
}

/** 创建响应（stage 为初始阶段） */
export interface IterationCreateResponse {
  readonly code: string;
  readonly stage: string;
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

/** 创建迭代（201 返回初始阶段；403/409 透出领域文案） */
export async function iterationCreate(
  token: string,
  request: IterationCreateRequest,
): Promise<IterationCreateResponse> {
  return send<IterationCreateResponse>(ITERATION_CREATE_ENDPOINTS.create, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
