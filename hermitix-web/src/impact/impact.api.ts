/**
 * impact.api.ts —— 「需求影响分析」接口客户端（FR-M20 影响分析 / G86 前端切片）。
 *
 * 契约真源＝hermitix-orbit TraceController：
 *   - GET /api/v1/mgmt/trace/requirements/{code}/impact → 200 {requirement, impacted:[受影响对象码]}
 *     （impacted 空数组＝无影响正常业务态 200；FR-M19 裁剪在后端）
 *
 * 权限口径（FR-M02）：查询需 trace:read——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit TraceController） */
export const IMPACT_ENDPOINTS = {
  impact: (code: string): string => `/api/v1/mgmt/trace/requirements/${encodeURIComponent(code)}/impact`,
} as const;

/** 影响分析响应（impacted 为受影响对象码清单） */
export interface ImpactResponse {
  readonly requirement: string;
  readonly impacted: readonly string[];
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

/** 查询某需求的影响面（空数组＝无影响正常业务态） */
export async function requirementImpact(token: string, code: string): Promise<ImpactResponse> {
  return send<ImpactResponse>(IMPACT_ENDPOINTS.impact(code), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
