/**
 * datapoolentry.api.ts —— 「数据池条目登记」接口客户端（FR-M12 / G164 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit DataFactoryController：
 *   - POST /api/v1/testing/pools/{pool}/entries {key,value}
 *     → 201 {pool,key} / 409 {message:对象不存在|重复} / 403 {message:无权限}
 *
 * 权限口径（FR-M02 接口侧＋FR-M12 造数）：登记需 datafactory:write——403 由后端统一拒绝，
 * 前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit DataFactoryController） */
export const DATA_POOL_ENTRY_ENDPOINTS = {
  add: (pool: string): string => `/api/v1/testing/pools/${encodeURIComponent(pool)}/entries`,
} as const;

/** 登记请求体（key 条目键；value 条目值） */
export interface DataPoolEntryRequest {
  readonly key: string;
  readonly value: string;
}

/** 登记响应（pool 池码；key 条目键回显） */
export interface DataPoolEntryResponse {
  readonly pool: string;
  readonly key: string;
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

/** 登记数据池条目（201 返回池码与条目键回显；403/409 透出领域文案） */
export async function dataPoolEntryAdd(
  token: string,
  pool: string,
  request: DataPoolEntryRequest,
): Promise<DataPoolEntryResponse> {
  return send<DataPoolEntryResponse>(DATA_POOL_ENTRY_ENDPOINTS.add(pool), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
