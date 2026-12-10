/**
 * stakeholderref.api.ts —— 「干系人引用登记」接口客户端（FR-M06 / G120 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit CharterController：
 *   - POST /api/v1/mgmt/stakeholders/{id}/references {referencer}
 *     → 201 {id,referenced:true} / 409 {message:对象不存在} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：登记引用需 **charter:stakeholder**（干系人专项授权，与 charter:write
 * 分离）——403 由后端统一拒绝，前端不本地补偿。referencer 缺省由后端 UNKNOWN 兜底。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CharterController） */
export const STAKEHOLDER_REF_ENDPOINTS = {
  reference: (id: string): string => `/api/v1/mgmt/stakeholders/${encodeURIComponent(id)}/references`,
} as const;

/** 引用登记请求体（referencer 为引用者标识） */
export interface StakeholderRefRequest {
  readonly referencer: string;
}

/** 登记响应（referenced 恒 true） */
export interface StakeholderRefResponse {
  readonly id: string;
  readonly referenced: boolean;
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

/** 登记干系人引用（201 返回引用布尔；403/409 透出领域文案） */
export async function stakeholderReference(
  token: string,
  id: string,
  request: StakeholderRefRequest,
): Promise<StakeholderRefResponse> {
  return send<StakeholderRefResponse>(STAKEHOLDER_REF_ENDPOINTS.reference(id), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
