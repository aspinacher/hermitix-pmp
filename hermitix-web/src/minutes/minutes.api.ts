/**
 * minutes.api.ts —— 「会议纪要反查」接口客户端（FR-M08 会议纪要 / G90 前端切片）。
 *
 * 契约真源＝hermitix-orbit CollaborationController：
 *   - GET /api/v1/mgmt/collab/meetings/{meetingCode}/minutes → 200 {meeting, minutesDoc}
 *     / 409 {message:对象不存在——该会议未关联纪要} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：查看需 collab:read——403 由后端统一拒绝，前端不本地补偿。
 * 关联纪要需 collab:write（本页只读，不触发写操作）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CollaborationController） */
export const MINUTES_ENDPOINTS = {
  minutes: (meetingCode: string): string => `/api/v1/mgmt/collab/meetings/${encodeURIComponent(meetingCode)}/minutes`,
} as const;

/** 纪要响应（minutesDoc 为纪要文档标识） */
export interface MinutesResponse {
  readonly meeting: string;
  readonly minutesDoc: string;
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

/** 按会议反查纪要文档（409＝会议未关联纪要，透出领域文案） */
export async function meetingMinutes(token: string, meetingCode: string): Promise<MinutesResponse> {
  return send<MinutesResponse>(MINUTES_ENDPOINTS.minutes(meetingCode), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
