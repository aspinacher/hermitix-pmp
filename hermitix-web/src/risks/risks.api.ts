/**
 * risks.api.ts —— 「风险清单」接口客户端（FR-M26 / G94 前端切片）。
 *
 * 契约真源＝hermitix-orbit RiskController：
 *   - GET /api/v1/mgmt/risks → 200 {items:[{code,title,level,state,projectCode,owner}], total}
 *     （空列表＝正常业务态 200，禁把 409 门禁口径误用于运行时 API）
 *
 * 条目裁剪口径（FR-M27，后端已落地）：列表按调用者可见项目裁剪（projectCode null
 * ＝全局对象所有人可见）——前端不做二次过滤，也不做计数补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit RiskController） */
export const RISK_ENDPOINTS = {
  list: '/api/v1/mgmt/risks',
} as const;

/** 风险行（后端字段直映；projectCode null＝全局对象） */
export interface RiskRow {
  readonly code: string;
  readonly title: string;
  readonly level: string;
  readonly state: string;
  readonly projectCode: string | null;
  readonly owner: string;
}

export interface RiskListResponse {
  readonly items: readonly RiskRow[];
  readonly total: number;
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

/** 拉取风险明细列表（后端已按调用者可见项目裁剪） */
export async function riskList(token: string): Promise<RiskListResponse> {
  return send<RiskListResponse>(RISK_ENDPOINTS.list, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
