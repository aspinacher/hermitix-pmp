/**
 * collab.api.ts —— 「迭代进度」接口客户端（FR-M16 / G64 前端切片）。
 *
 * 契约真源＝hermitix-orbit CollaborationController：
 *   - GET /api/v1/mgmt/collab/iterations/{code}/progress → 200 {iteration, progress}
 *     / 409 {message:对象不存在} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：查询需 collab:read——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CollaborationController） */
export const COLLAB_ENDPOINTS = {
  progress: (code: string): string => `/api/v1/mgmt/collab/iterations/${encodeURIComponent(code)}/progress`,
} as const;

/** 迭代进度响应（progress 为 0-100 数值） */
export interface IterationProgressResponse {
  readonly iteration: string;
  readonly progress: number;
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

/** 查询迭代进度（0-100） */
export async function iterationProgress(token: string, code: string): Promise<IterationProgressResponse> {
  return send<IterationProgressResponse>(COLLAB_ENDPOINTS.progress(code), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
