/**
 * layout.api.ts —— 「工作台布局」接口客户端（FR-M30 / G72 前端切片）。
 *
 * 契约真源＝hermitix-orbit LayoutController：
 *   - GET /api/v1/access/layout/{breakpoint} → 200 {breakpoint, layout}
 *     （layout 为 JSON 字符串；损坏/版本不符后端回落默认——永不报错白屏）
 *
 * 口径（FR-M30 工作台布局自定义）：查看需 layout:read（403 由后端统一拒绝，
 * 前端不本地补偿）；保存与重置需 layout:write（本页只读，不触发写操作）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit LayoutController） */
export const LAYOUT_ENDPOINTS = {
  load: (breakpoint: string): string => `/api/v1/access/layout/${encodeURIComponent(breakpoint)}`,
} as const;

/** 布局响应（layout 为 JSON 字符串——后端真源） */
export interface LayoutResponse {
  readonly breakpoint: string;
  readonly layout: string;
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

/** 拉取某断点的工作台布局（损坏/版本不符后端回落默认） */
export async function loadLayout(token: string, breakpoint: string): Promise<LayoutResponse> {
  return send<LayoutResponse>(LAYOUT_ENDPOINTS.load(breakpoint), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
