/**
 * brokennlinks —— 「追溯断链」接口客户端（FR-M20 追溯 / G77 前端切片）。
 *
 * 契约真源＝hermitix-orbit TraceController：
 *   - GET /api/v1/mgmt/trace/broken-links → 200 {items:[{source,kind,target,reason}], total}
 *     （空列表＝无断链正常业务态 200；FR-M19 无权限内容不出现在结果与计数中——裁剪在后端）
 *
 * 权限口径（FR-M02）：查询需 trace:read——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit TraceController） */
export const BROKEN_LINK_ENDPOINTS = {
  list: '/api/v1/mgmt/trace/broken-links',
} as const;

/** 断链行（source 为来源码；kind 为来源类型；target 为目标码；reason 为断链原因） */
export interface BrokenLinkRow {
  readonly source: string;
  readonly kind: string;
  readonly target: string;
  readonly reason: string;
}

export interface BrokenLinkListResponse {
  readonly items: readonly BrokenLinkRow[];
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

/** 拉取追溯断链列表（空列表＝无断链正常业务态） */
export async function brokenLinkList(token: string): Promise<BrokenLinkListResponse> {
  return send<BrokenLinkListResponse>(BROKEN_LINK_ENDPOINTS.list, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
