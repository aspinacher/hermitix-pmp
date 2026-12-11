/**
 * workhourlog.api.ts —— 「迭代工时登记」接口客户端（FR-M08 / G125 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit CollaborationController：
 *   - POST /api/v1/mgmt/collab/iterations/{code}/work-hours {id,person,hours}
 *     → 201 {iteration,person} / 409 {message:对象不存在|重复} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：登记需 collab:write——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CollaborationController） */
export const WORK_HOUR_ENDPOINTS = {
  log: (code: string): string => `/api/v1/mgmt/collab/iterations/${encodeURIComponent(code)}/work-hours`,
} as const;

/** 登记请求体（id/person/hours 三字段——id 为工时记录标识） */
export interface WorkHourLogRequest {
  readonly id: string;
  readonly person: string;
  readonly hours: number;
}

/** 登记响应（iteration/person 为两端回显） */
export interface WorkHourLogResponse {
  readonly iteration: string;
  readonly person: string;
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

/** 登记迭代工时（201 返回两端回显；403/409 透出领域文案） */
export async function workHourLog(
  token: string,
  code: string,
  request: WorkHourLogRequest,
): Promise<WorkHourLogResponse> {
  return send<WorkHourLogResponse>(WORK_HOUR_ENDPOINTS.log(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
