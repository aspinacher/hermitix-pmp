/**
 * schedulerclaim.api.ts —— 「调度任务取用」接口客户端（FR-M14 / G169 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit SchedulerController：
 *   - POST /api/v1/testing/scheduler/claims {nodeId,taskId}
 *     → 201 {nodeId,taskId} / 409 {message:对象不存在|任务不可取} / 403 {message:无权限}
 *
 * 权限口径（FR-M02 接口侧＋执行平权原则）：取用需 scheduler:write——节点注册/心跳/
 * 取任务/任务执行/偏移/上报全链执行平台写统一 scheduler:write、统一 403 统一文案，
 * 前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit SchedulerController） */
export const SCHEDULER_CLAIM_ENDPOINTS = {
  claim: '/api/v1/testing/scheduler/claims',
} as const;

/** 取用请求体（nodeId 节点标识；taskId 任务标识） */
export interface SchedulerClaimRequest {
  readonly nodeId: string;
  readonly taskId: string;
}

/** 取用响应（nodeId 节点标识回显；taskId 后端实际派发任务标识） */
export interface SchedulerClaimResponse {
  readonly nodeId: string;
  readonly taskId: string;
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

/** 取用调度任务（201 返回节点与任务标识；403/409 透出领域文案） */
export async function schedulerClaim(
  token: string,
  request: SchedulerClaimRequest,
): Promise<SchedulerClaimResponse> {
  return send<SchedulerClaimResponse>(SCHEDULER_CLAIM_ENDPOINTS.claim, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
