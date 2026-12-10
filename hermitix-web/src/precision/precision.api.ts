/**
 * precision.api.ts —— 「精准测试推荐」接口客户端（FR-M24 / G66 前端切片）。
 *
 * 契约真源＝hermitix-orbit PrecisionController：
 *   - GET /api/v1/testing/recommendations → 200 {items:[{code,changeRef,status,failNote}], total}
 *     （空列表＝正常业务态 200——推荐集按需生成，无变更即无推荐；
 *      禁把 409 门禁口径误用于运行时 API）
 *
 * 权限口径（FR-M02）：查询需 precision:read——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit PrecisionController） */
export const PRECISION_ENDPOINTS = {
  list: '/api/v1/testing/recommendations',
} as const;

/** 推荐行（后端字段直映；failNote 为失败备注，可为空） */
export interface RecommendationRow {
  readonly code: string;
  readonly changeRef: string;
  readonly status: string;
  readonly failNote: string | null;
}

export interface RecommendationListResponse {
  readonly items: readonly RecommendationRow[];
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

/** 拉取精准测试推荐列表（空列表＝正常业务态——推荐集按需生成） */
export async function recommendationList(token: string): Promise<RecommendationListResponse> {
  return send<RecommendationListResponse>(PRECISION_ENDPOINTS.list, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
