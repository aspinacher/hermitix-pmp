/**
 * reviewcreate.api.ts —— 「评审创建」接口客户端（FR-M11 / G145 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit ReviewController：
 *   - POST /api/v1/mgmt/reviews {code,targetCode,kind}
 *     → 201 {code,status} / 409 {message:对象不存在|非法类型} / 403 {message:无权限}
 *
 * 权限口径（FR-M02 接口侧＋关键状态变更）：创建需 review:write——403 由后端统一拒绝，
 * 前端不本地补偿。kind 为 ReviewKind 枚举名（DESIGN/TECH/SECURITY）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit ReviewController） */
export const REVIEW_CREATE_ENDPOINTS = {
  open: '/api/v1/mgmt/reviews',
} as const;

/** 创建请求体（code 评审码；targetCode 目标码；kind ReviewKind 枚举名） */
export interface ReviewCreateRequest {
  readonly code: string;
  readonly targetCode: string;
  readonly kind: string;
}

/** 创建响应（status 为初始状态 label） */
export interface ReviewCreateResponse {
  readonly code: string;
  readonly status: string;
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

/** 创建评审（201 返回初始状态；403/409 透出领域文案） */
export async function reviewCreate(
  token: string,
  request: ReviewCreateRequest,
): Promise<ReviewCreateResponse> {
  return send<ReviewCreateResponse>(REVIEW_CREATE_ENDPOINTS.open, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
