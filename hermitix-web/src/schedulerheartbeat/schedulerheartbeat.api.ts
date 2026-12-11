/**
 * schedulerheartbeat.api.ts —— 「调度心跳」接口客户端（FR-M14 / G168 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit SchedulerController：
 *   - POST /api/v1/testing/scheduler/nodes/{nodeId}/heartbeat
 *     → 200 {nodeId,ready} / 409 {message:对象不存在} / 403 {message:无权限}
 *   （ready 恒为 true——心跳即就绪信号；无请求体，契约真源无 body）
 *
 * 权限口径（FR-M02 接口侧＋执行平权原则）：心跳需 scheduler:write——节点注册/心跳/
 * 取任务/任务执行/偏移/上报全链执行平台写统一 scheduler:write、统一 403 统一文案，
 * 前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit SchedulerController） */
export const SCHEDULER_HEARTBEAT_ENDPOINTS = {
  heartbeat: (nodeId: string): string =>
    `/api/v1/testing/scheduler/nodes/${encodeURIComponent(nodeId)}/heartbeat`,
} as const;

/** 心跳响应（nodeId 节点标识回显；ready 恒 true——心跳即就绪信号） */
export interface SchedulerHeartbeatResponse {
  readonly nodeId: string;
  readonly ready: boolean;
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

/** 上报调度心跳（200 返回节点标识与就绪状态；403/409 透出领域文案） */
export async function schedulerHeartbeat(
  token: string,
  nodeId: string,
): Promise<SchedulerHeartbeatResponse> {
  return send<SchedulerHeartbeatResponse>(SCHEDULER_HEARTBEAT_ENDPOINTS.heartbeat(nodeId), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
  });
}
