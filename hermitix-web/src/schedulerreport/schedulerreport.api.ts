/**
 * schedulerreport.api.ts —— 「调度执行上报」接口客户端（FR-M14 / G170 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit SchedulerController：
 *   - POST /api/v1/testing/scheduler/reports {taskId,nodeId,seq,state,detail}
 *     → 200 {taskId,seq,state} / 409 {message:对象不存在|非法状态} / 403 {message:无权限}
 *
 * 权限口径（FR-M02 接口侧＋执行平权原则）：上报需 scheduler:write——注册/心跳/取任务/
 * 执行/偏移/上报全链执行平台写统一 scheduler:write、统一 403 统一文案，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit SchedulerController） */
export const SCHEDULER_REPORT_ENDPOINTS = {
  report: '/api/v1/testing/scheduler/reports',
} as const;

/** 上报请求体（taskId 任务标识；nodeId 节点标识；seq 进度序号；state 执行状态；detail 明细） */
export interface SchedulerReportRequest {
  readonly taskId: string;
  readonly nodeId: string;
  readonly seq: number;
  readonly state: string;
  readonly detail: string;
}

/** 上报响应（taskId/seq/state 为后端接受的上报回显） */
export interface SchedulerReportResponse {
  readonly taskId: string;
  readonly seq: number;
  readonly state: string;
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

/** 上报调度执行进度（200 返回后端接受的上报回显；403/409 透出领域文案） */
export async function schedulerReport(
  token: string,
  request: SchedulerReportRequest,
): Promise<SchedulerReportResponse> {
  return send<SchedulerReportResponse>(SCHEDULER_REPORT_ENDPOINTS.report, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
