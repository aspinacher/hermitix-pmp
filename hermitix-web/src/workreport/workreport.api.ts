/**
 * workreport.api.ts —— 「工作汇报登记」接口客户端（FR-M08 / G128 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit CollaborationController：
 *   - POST /api/v1/mgmt/collab/iterations/{code}/reports {id?,person?,content}
 *     → 201 {id,person} / 409 {message:对象不存在|迭代必须存在} / 403 {message:无权限}
 *   （id 可省略——后端 nanoTime 兜底；person 可省略——后端当前用户兜底；
 *     **content 必填**——后端领域守卫拒绝空内容）
 *
 * 权限口径（FR-M02）：登记需 collab:write——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CollaborationController） */
export const WORK_REPORT_ENDPOINTS = {
  log: (code: string): string => `/api/v1/mgmt/collab/iterations/${encodeURIComponent(code)}/reports`,
} as const;

/** 汇报请求体（id/person 可空＝后端兜底；content 必填） */
export interface WorkReportRequest {
  readonly id: string | null;
  readonly person: string | null;
  readonly content: string;
}

/** 登记响应（person 为登记后人员——可能为后端兜底的当前用户） */
export interface WorkReportResponse {
  readonly id: string;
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

/** 登记工作汇报（201 返回标识与人员；403/409 透出领域文案） */
export async function workReportLog(
  token: string,
  code: string,
  request: WorkReportRequest,
): Promise<WorkReportResponse> {
  const body: Record<string, string> = { content: request.content };
  if (request.id !== null && request.id !== '') {
    body.id = request.id;
  }
  if (request.person !== null && request.person !== '') {
    body.person = request.person;
  }
  return send<WorkReportResponse>(WORK_REPORT_ENDPOINTS.log(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
}
