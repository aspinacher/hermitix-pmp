/**
 * boardimport.api.ts —— 「看板卡片导入」接口客户端（FR-M08 / G130 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit CollaborationController：
 *   - POST /api/v1/mgmt/collab/iterations/{code}/board [{id,title,column}...]
 *     → 200 {iteration,imported} / 409 {message:对象不存在|导入失败} / 403 {message:无权限}
 *   （请求体为卡片数组——批量导入语义；imported 为成功导入计数）
 *
 * 权限口径（FR-M02）：导入需 collab:write——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CollaborationController） */
export const BOARD_IMPORT_ENDPOINTS = {
  import: (code: string): string => `/api/v1/mgmt/collab/iterations/${encodeURIComponent(code)}/board`,
} as const;

/** 卡片请求体（id 卡片标识；title 标题；column 列名） */
export interface BoardCardRequest {
  readonly id: string;
  readonly title: string;
  readonly column: string;
}

/** 导入响应（imported 为成功导入计数——批量导入部分失败时仍可能 200） */
export interface BoardImportResponse {
  readonly iteration: string;
  readonly imported: number;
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

/** 批量导入看板卡片（200 返回导入计数；403/409 透出领域文案） */
export async function boardImport(
  token: string,
  code: string,
  cards: readonly BoardCardRequest[],
): Promise<BoardImportResponse> {
  return send<BoardImportResponse>(BOARD_IMPORT_ENDPOINTS.import(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(cards),
  });
}
