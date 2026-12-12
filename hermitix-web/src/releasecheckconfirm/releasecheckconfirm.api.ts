/**
 * releasecheckconfirm.api.ts —— 「发布检查项确认」接口客户端（FR-M15 / G176 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit ReleaseController：
 *   - POST /api/v1/release/orders/{code}/checks/{item} {status,confirmer}
 *     → 200 {releaseCode,item} / 409 {message:对象不存在|非法状态} / 403 {message:无权限}
 *   （status 为 CheckStatus 枚举名：PENDING/PASSED/FAILED——后端 valueOf 校验非法值 409）
 *
 * 权限口径（FR-M02 接口侧＋发布域按项目维度判定）：确认需 release:write（后端按
 * 发布单解析项目码参与判定）——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit ReleaseController） */
export const RELEASE_CHECK_ENDPOINTS = {
  confirm: (code: string, item: string): string =>
    `/api/v1/release/orders/${encodeURIComponent(code)}/checks/${encodeURIComponent(item)}`,
} as const;

/** 确认请求体（status CheckStatus 枚举名；confirmer 确认人） */
export interface ReleaseCheckConfirmRequest {
  readonly status: string;
  readonly confirmer: string;
}

/** 确认响应（releaseCode/item 两端回显） */
export interface ReleaseCheckConfirmResponse {
  readonly releaseCode: string;
  readonly item: string;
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

/**
 * 确认发布检查项（200 返回发布单与检查项回显；403/409 透出领域文案）。
 * status 为 CheckStatus 枚举名（PENDING/PASSED/FAILED）——非法值由后端 valueOf 拒绝。
 */
export async function releaseCheckConfirm(
  token: string,
  code: string,
  item: string,
  request: ReleaseCheckConfirmRequest,
): Promise<ReleaseCheckConfirmResponse> {
  return send<ReleaseCheckConfirmResponse>(RELEASE_CHECK_ENDPOINTS.confirm(code, item), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
