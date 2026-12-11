/**
 * automationrun.api.ts —— 「自动化执行登记」接口客户端（FR-M21 / G131 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit AutomationController：
 *   - POST /api/v1/testing/automation/runs {id,specCode,trigger,verdict,retryPolicy?,attempt?}
 *     → 201 {id,specVersion,verdict,flakyNote} / 409 {message:对象不存在|重复} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：登记执行需 automation:write（写入留痕）——403 由后端统一拒绝，
 * 前端不本地补偿。retryPolicy 缺省后端兜底空串；attempt 缺省兜底 1。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit AutomationController） */
export const AUTOMATION_RUN_CREATE_ENDPOINTS = {
  run: '/api/v1/testing/automation/runs',
} as const;

/** 登记请求体（retryPolicy/attempt 可省略——后端兜底空串与 1） */
export interface AutomationRunCreateRequest {
  readonly id: string;
  readonly specCode: string;
  readonly trigger: string;
  readonly verdict: string;
  readonly retryPolicy: string | null;
  readonly attempt: number | null;
}

/** 登记响应（specVersion 为执行时规格版本；flakyNote 为 flaky 判定备注） */
export interface AutomationRunCreateResponse {
  readonly id: string;
  readonly specVersion: number;
  readonly verdict: string;
  readonly flakyNote: string;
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

/** 登记自动化执行（201 返回版本/判定/flaky 备注；403/409 透出领域文案） */
export async function automationRunCreate(
  token: string,
  request: AutomationRunCreateRequest,
): Promise<AutomationRunCreateResponse> {
  const body: Record<string, string | number> = {
    id: request.id,
    specCode: request.specCode,
    trigger: request.trigger,
    verdict: request.verdict,
  };
  if (request.retryPolicy !== null && request.retryPolicy !== '') {
    body.retryPolicy = request.retryPolicy;
  }
  if (request.attempt !== null && request.attempt > 0) {
    body.attempt = request.attempt;
  }
  return send<AutomationRunCreateResponse>(AUTOMATION_RUN_CREATE_ENDPOINTS.run, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
}
