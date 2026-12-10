/**
 * artifact.api.ts —— 「制品清单」接口客户端（FR-M14 / G59 前端切片）。
 *
 * 契约真源＝hermitix-orbit ArtifactController：
 *   - GET /api/v1/release/artifacts → 200 {items:[{code,name,type,sizeBytes,checksum}], total}
 *     （空列表＝正常业务态 200，禁把 409 门禁口径误用于运行时 API）
 *
 * 权限口径（FR-M02）：查询需 artifact:read；下载令牌签发为独立授权（artifact:token）——
 * 403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit ArtifactController） */
export const ARTIFACT_ENDPOINTS = {
  list: '/api/v1/release/artifacts',
} as const;

/** 制品行（后端字段直映；sizeBytes 为字节数，checksum 为校验和） */
export interface ArtifactRow {
  readonly code: string;
  readonly name: string;
  readonly type: string;
  readonly sizeBytes: number;
  readonly checksum: string;
}

export interface ArtifactListResponse {
  readonly items: readonly ArtifactRow[];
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

/** 拉取制品清单（空列表＝正常业务态） */
export async function artifactList(token: string): Promise<ArtifactListResponse> {
  return send<ArtifactListResponse>(ARTIFACT_ENDPOINTS.list, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
