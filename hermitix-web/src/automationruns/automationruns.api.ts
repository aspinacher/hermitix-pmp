/**
 * automationruns.api.ts —— 「自动化执行计数」接口客户端（FR-M21 / G87 前端切片）。
 *
 * 契约真源＝hermitix-orbit AutomationController：
 *   - GET /api/v1/testing/automation/specs/{code}/runs → 200 {items: <计数>, total: <计数>}
 *     （契约现状：items 与 total 均为数量——明细投影待后端扩展，诚实登记）
 *
 * 权限口径（FR-M02）：查看需 automation:read——403 由后端统一拒绝，前端不本地补偿。
 * 执行/转缺陷需 automation:write（本页只读，不触发写操作）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit AutomationController） */
export const AUTOMATION_RUN_ENDPOINTS = {
  runs: (code: string): string => `/api/v1/testing/automation/specs/${encodeURIComponent(code)}/runs`,
} as const;

export interface AutomationRunsResponse {
  /** 计数（后端把 items 与 total 均填为数量——契约现状） */
  readonly items: number;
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

/** 拉取某规格自动化执行计数（契约现状：items 与 total 均为数量） */
export async function automationRuns(token: string, code: string): Promise<AutomationRunsResponse> {
  return send<AutomationRunsResponse>(AUTOMATION_RUN_ENDPOINTS.runs(code), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
