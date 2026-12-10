/**
 * defects.api.ts —— 「缺陷列表」接口客户端（FR-M11 / G46 前端切片）。
 *
 * 契约真源＝hermitix-orbit DefectController：
 *   - GET  /api/v1/testing/defects        → 200 {items:[{code,title,severity,projectCode,status,sourceCase}], total}
 *   - GET  /api/v1/testing/defects/stats  → 200 {<severity>: count}（聚合口径随调用者可见项目）
 *
 * 读裁剪口径（FR-M19＋FR-M27，后端已落地）：列表与统计按调用者可见项目返回——
 * 前端不做二次过滤，也不对 403 做本地补偿（禁自行过滤与计数补偿）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理，真实目标由
 * HERMITIX_BACKEND_ORIGIN 注入），禁在本文件写绝对地址或端口。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit DefectController） */
export const DEFECT_ENDPOINTS = {
  list: '/api/v1/testing/defects',
  stats: '/api/v1/testing/defects/stats',
} as const;

/** 缺陷行（后端字段直映；projectCode 为读裁剪依据，后端恒透出） */
export interface DefectRow {
  readonly code: string;
  readonly title: string;
  readonly severity: string;
  readonly projectCode: string | null;
  readonly status: string;
  readonly sourceCase: string | null;
}

export interface DefectListResponse {
  readonly items: readonly DefectRow[];
  readonly total: number;
}

/** 按严重度统计（键=P1/P2…；值=该调用者可见计数） */
export type DefectStats = Readonly<Record<string, number>>;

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

/** 拉取缺陷列表（后端已按调用者可见项目裁剪） */
export async function defectList(token: string): Promise<DefectListResponse> {
  return send<DefectListResponse>(DEFECT_ENDPOINTS.list, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}

/** 拉取按严重度统计（后端已按调用者可见项目聚合） */
export async function defectStats(token: string): Promise<DefectStats> {
  return send<DefectStats>(DEFECT_ENDPOINTS.stats, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
