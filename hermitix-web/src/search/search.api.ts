/**
 * search.api.ts —— 「全局搜索」接口客户端（FR-M19 全局搜索 / G75 前端切片）。
 *
 * 契约真源＝hermitix-orbit TraceController：
 *   - GET /api/v1/mgmt/trace/search?q={keyword}
 *     → 200 {items:[{domain,code,title,snippet}], total}
 *     （空列表＝无命中正常业务态 200；结果按调用者可见项目裁剪 FR-M19）
 *
 * 权限口径（FR-M02）：查询需 trace:read——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit TraceController） */
export const SEARCH_ENDPOINTS = {
  search: (q: string): string => `/api/v1/mgmt/trace/search?q=${encodeURIComponent(q)}`,
} as const;

/** 命中行（domain 为所属域；snippet 为命中片段） */
export interface SearchHitRow {
  readonly domain: string;
  readonly code: string;
  readonly title: string;
  readonly snippet: string | null;
}

export interface SearchHitsResponse {
  readonly items: readonly SearchHitRow[];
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

/** 全局搜索（空列表＝无命中正常业务态） */
export async function globalSearch(token: string, q: string): Promise<SearchHitsResponse> {
  return send<SearchHitsResponse>(SEARCH_ENDPOINTS.search(q), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
