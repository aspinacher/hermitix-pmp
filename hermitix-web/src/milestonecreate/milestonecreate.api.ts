/**
 * milestonecreate.api.ts —— 「里程碑创建」接口客户端（FR-M06 / G102 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit CharterController：
 *   - POST /api/v1/mgmt/charters/{code}/milestones {code,name,amount,dueDate}
 *     → 201 {code,amount} / 409 {message:立项单不存在|重复} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：创建需 charter:write——403 由后端统一拒绝，前端不本地补偿。
 * amount 为金额字符串（后端 BigDecimal 解析）；dueDate 为 ISO-8601 即时串（后端 Instant 解析）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CharterController） */
export const MILESTONE_CREATE_ENDPOINTS = {
  create: (charterCode: string): string => `/api/v1/mgmt/charters/${encodeURIComponent(charterCode)}/milestones`,
} as const;

/** 创建请求体（code/name/amount/dueDate 四字段——amount 金额串；dueDate ISO-8601 即时串） */
export interface MilestoneCreateRequest {
  readonly code: string;
  readonly name: string;
  readonly amount: string;
  readonly dueDate: string;
}

/** 创建响应（amount 为金额数值串） */
export interface MilestoneCreateResponse {
  readonly code: string;
  readonly amount: string;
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

/** 在某立项单下创建里程碑（201 返回金额；403/409 透出领域文案） */
export async function milestoneCreate(
  token: string,
  charterCode: string,
  request: MilestoneCreateRequest,
): Promise<MilestoneCreateResponse> {
  return send<MilestoneCreateResponse>(MILESTONE_CREATE_ENDPOINTS.create(charterCode), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
