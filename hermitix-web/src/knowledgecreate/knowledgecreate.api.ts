/**
 * knowledgecreate.api.ts —— 「知识文档创建」接口客户端（FR-M25 / G113 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit KnowledgeController：
 *   - POST /api/v1/mgmt/knowledge/docs {code,title,parentCode}
 *     → 201 {code} / 409 {message:对象不存在|重复} / 403 {message:无权限}
 *
 * 权限口径（FR-M02＋FR-M25）：创建需 knowledge:write——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit KnowledgeController） */
export const KNOWLEDGE_CREATE_ENDPOINTS = {
  create: '/api/v1/mgmt/knowledge/docs',
} as const;

/** 创建请求体（code/title/parentCode 三字段——parentCode 可空＝根文档） */
export interface KnowledgeDocCreateRequest {
  readonly code: string;
  readonly title: string;
  readonly parentCode: string;
}

/** 创建响应 */
export interface KnowledgeDocCreateResponse {
  readonly code: string;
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

/** 创建知识文档（201 返回文档码；403/409 透出领域文案） */
export async function knowledgeDocCreate(
  token: string,
  request: KnowledgeDocCreateRequest,
): Promise<KnowledgeDocCreateResponse> {
  return send<KnowledgeDocCreateResponse>(KNOWLEDGE_CREATE_ENDPOINTS.create, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
