/**
 * integrationkeys.api.ts —— 「集成密钥清单」接口客户端（FR-M29 开放集成 / G97 前端切片）。
 *
 * 契约真源＝hermitix-orbit OpenIntegrationController：
 *   - GET /api/v1/openintegration/keys → 200 {items:[{keyId,holder,revoked}], total}
 *     / 409 {message:API Key 清单为空} / 403 {message:无权限}
 *
 * **安全口径（诚实登记）**：secretHash 为敏感哈希**禁透出**——投影仅含 keyId/holder/revoked
 * 三个可审计字段（后端已按此裁剪）。
 *
 * 权限口径（FR-M02）：查看需 openintegration:read——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit OpenIntegrationController） */
export const INTEGRATION_KEY_ENDPOINTS = {
  keys: '/api/v1/openintegration/keys',
} as const;

/** 密钥行（keyId 为密钥标识；holder 为持有人；revoked 为吊销布尔；secretHash 禁透出） */
export interface IntegrationKeyRow {
  readonly keyId: string;
  readonly holder: string;
  readonly revoked: boolean;
}

export interface IntegrationKeysResponse {
  readonly items: readonly IntegrationKeyRow[];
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

/** 拉取集成密钥清单（空态为 409 数据未初始化；secretHash 禁透出） */
export async function integrationKeys(token: string): Promise<IntegrationKeysResponse> {
  return send<IntegrationKeysResponse>(INTEGRATION_KEY_ENDPOINTS.keys, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
