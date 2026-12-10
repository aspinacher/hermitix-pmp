/**
 * knowledge.api.ts —— 「知识文档计数」接口客户端（FR-M25 / G62 前端切片）。
 *
 * 契约真源＝hermitix-orbit KnowledgeController：
 *   - GET /api/v1/mgmt/knowledge/docs → 200 {items: <计数>, total: <计数>}
 *     （空列表＝正常业务态 200，禁把 409 门禁口径误用于运行时 API）
 *
 * **口径限制（后端现状，诚实登记）**：本端点只返回**计数**（items 与 total 均为
 * 数量），不透出文档明细行——前端只能展示计数卡。明细列表演进属后端投影扩展。
 *
 * 权限口径（FR-M02＋FR-M25）：查询需 knowledge:read——403 由后端统一拒绝，
 * 前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit KnowledgeController） */
export const KNOWLEDGE_ENDPOINTS = {
  docs: '/api/v1/mgmt/knowledge/docs',
} as const;

export interface KnowledgeDocsResponse {
  /** 计数（后端把 items 与 total 均填为数量——契约现状） */
  readonly items: number;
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

/** 拉取知识文档计数（空列表＝正常业务态） */
export async function knowledgeDocsCount(token: string): Promise<KnowledgeDocsResponse> {
  return send<KnowledgeDocsResponse>(KNOWLEDGE_ENDPOINTS.docs, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
