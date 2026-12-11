/**
 * datapoolrelease.api.ts —— 「数据取用释放」接口客户端（FR-M12 / G166 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit DataFactoryController：
 *   - POST /api/v1/testing/claims/{id}/release
 *     → 200 {id,released} / 409 {message:对象不存在} / 403 {message:无权限}
 *   （无请求体——释放为关键状态变更，由后端状态机判定，前端不本地编合法释放）
 *
 * 权限口径（FR-M02 接口侧＋FR-M12 造数）：释放需 datafactory:write——403 由后端统一拒绝，
 * 前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit DataFactoryController） */
export const DATA_POOL_RELEASE_ENDPOINTS = {
  release: (id: string): string => `/api/v1/testing/claims/${encodeURIComponent(id)}/release`,
} as const;

/** 释放响应（id 取用标识；released 释放后布尔） */
export interface DataPoolReleaseResponse {
  readonly id: string;
  readonly released: boolean;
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

/** 释放数据取用（200 返回释放后布尔；403/409 透出领域文案） */
export async function dataPoolRelease(token: string, id: string): Promise<DataPoolReleaseResponse> {
  return send<DataPoolReleaseResponse>(DATA_POOL_RELEASE_ENDPOINTS.release(id), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
  });
}
