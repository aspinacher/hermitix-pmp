/**
 * scheduleroffset.api.ts —— 「调度偏移提交」接口客户端（FR-M14 / G171 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit SchedulerController：
 *   - POST /api/v1/testing/scheduler/offsets?taskId={taskId}&offset={offset}
 *     → 200 {taskId,offset} / 409 {message:对象不存在} / 403 {message:无权限}
 *   （**taskId 与 offset 为 @RequestParam 查询参数，非请求体**——契约真源无 body，
 *     前端禁臆造 JSON 请求体）
 *
 * 权限口径（FR-M02 接口侧＋执行平权原则）：提交需 scheduler:write——注册/心跳/取任务/
 * 执行/偏移/上报全链执行平台写统一 scheduler:write、统一 403 统一文案，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit SchedulerController；参数走查询串） */
export const SCHEDULER_OFFSET_ENDPOINTS = {
  commit: '/api/v1/testing/scheduler/offsets',
} as const;

/** 提交响应（taskId 任务标识；offset 后端确认的已提交偏移） */
export interface SchedulerOffsetResponse {
  readonly taskId: string;
  readonly offset: number;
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
 * 提交调度偏移（参数走查询串——契约真源为 @RequestParam，无请求体）。
 * 返回后端确认的已提交偏移（非前端提交值——以后端返字段为准）。
 */
export async function schedulerOffsetCommit(
  token: string,
  taskId: string,
  offset: number,
): Promise<SchedulerOffsetResponse> {
  const query = new URLSearchParams({ taskId, offset: String(offset) });
  return send<SchedulerOffsetResponse>
    (`${SCHEDULER_OFFSET_ENDPOINTS.commit}?${query.toString()}`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
}
