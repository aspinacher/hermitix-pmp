/**
 * datafactory.api.ts —— 「造数数据行」接口客户端（FR-M12 / G58 前端切片）。
 *
 * 契约真源＝hermitix-orbit DataFactoryController：
 *   - GET /api/v1/testing/data-rows → 200 {items:[{id,scriptCode,claimId}], total}
 *     （空列表＝正常业务态 200，禁把 409 门禁口径误用于运行时 API）
 *
 * 权限口径（FR-M02）：查询需 datafactory:read——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit DataFactoryController） */
export const DATAFACTORY_ENDPOINTS = {
  dataRows: '/api/v1/testing/data-rows',
} as const;

/** 数据行（后端字段直映；claimId 为取用留痕，可为空） */
export interface DataRow {
  readonly id: string;
  readonly scriptCode: string;
  readonly claimId: string | null;
}

export interface DataRowListResponse {
  readonly items: readonly DataRow[];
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

/** 拉取数据行列表（空列表＝正常业务态） */
export async function dataRowList(token: string): Promise<DataRowListResponse> {
  return send<DataRowListResponse>(DATAFACTORY_ENDPOINTS.dataRows, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
