/**
 * schedulersample.api.ts —— 「调度样例登记」接口客户端（FR-M14 / G172 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit SchedulerController：
 *   - POST /api/v1/testing/scheduler/samples?taskId={taskId}
 *     → 201 {taskId,persisted} / 409 {message:对象不存在} / 403 {message:无权限}
 *   （**taskId 为 @RequestParam 查询参数，非请求体**——契约真源无 body，前端禁臆造）
 *
 * 权限口径（FR-M02 接口侧＋执行平权原则）：登记需 scheduler:write——注册/心跳/取任务/
 * 执行/偏移/上报/样例全链执行平台写统一 scheduler:write、统一 403 统一文案，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit SchedulerController；参数走查询串） */
export const SCHEDULER_SAMPLE_ENDPOINTS = {
  persist: '/api/v1/testing/scheduler/samples',
} as const;

/** 登记响应（taskId 任务标识；persisted 恒 true——后端受理即落存） */
export interface SchedulerSampleResponse {
  readonly taskId: string;
  readonly persisted: boolean;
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

/**
 * 登记调度执行样例（参数走查询串——契约真源为 @RequestParam，无请求体）。
 * persisted 恒 true——后端受理即落存，前端不本地置假。
 */
export async function schedulerSamplePersist(
  token: string,
  taskId: string,
): Promise<SchedulerSampleResponse> {
  const query = new URLSearchParams({ taskId });
  return send<SchedulerSampleResponse>
    (`${SCHEDULER_SAMPLE_ENDPOINTS.persist}?${query.toString()}`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
}
