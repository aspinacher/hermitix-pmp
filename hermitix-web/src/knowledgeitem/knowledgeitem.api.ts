/**
 * knowledgeitem.api.ts —— 「知识条目创建」接口客户端（FR-M25 / G115 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit KnowledgeController：
 *   - POST /api/v1/mgmt/knowledge/items {code,title,content,sourceRef}
 *     → 201 {code,sourceRef} / 409 {message:对象不存在|重复|来源缺} / 403 {message:无权限}
 *
 * 口径（FR-M25「知识条目来源关联必填——禁无据经验」）：sourceRef 必填由后端领域守卫拒绝，
 * 前端透出领域文案；knowledge:write 权限判定在后端。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit KnowledgeController） */
export const KNOWLEDGE_ITEM_ENDPOINTS = {
  create: '/api/v1/mgmt/knowledge/items',
} as const;

/** 条目创建请求体（code/title/content/sourceRef 四字段——sourceRef 来源关联必填） */
export interface KnowledgeItemCreateRequest {
  readonly code: string;
  readonly title: string;
  readonly content: string;
  readonly sourceRef: string;
}

/** 创建响应（sourceRef 为来源关联回显） */
export interface KnowledgeItemCreateResponse {
  readonly code: string;
  readonly sourceRef: string;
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

/** 创建知识条目（201 返回来源关联回显；403/409 透出领域文案） */
export async function knowledgeItemCreate(
  token: string,
  request: KnowledgeItemCreateRequest,
): Promise<KnowledgeItemCreateResponse> {
  return send<KnowledgeItemCreateResponse>(KNOWLEDGE_ITEM_ENDPOINTS.create, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
