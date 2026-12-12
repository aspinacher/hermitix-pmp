/**
 * acceptanceopen.api.ts —— 「验收单开启」接口客户端（FR-M15 / G178 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit ReleaseController：
 *   - POST /api/v1/release/acceptances {code,releaseCode,requirementCodes}
 *     → 201 {code} / 409 {message:对象不存在|重复} / 403 {message:无权限}
 *
 * 权限口径（FR-M02 接口侧＋发布域按项目维度判定）：开启需 release:write（后端按
 * releaseCode 解析项目码参与判定）——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit ReleaseController） */
export const ACCEPTANCE_OPEN_ENDPOINTS = {
  open: '/api/v1/release/acceptances',
} as const;

/** 开启请求体（code 验收单码；releaseCode 发布单码；requirementCodes 需求码列表） */
export interface AcceptanceOpenRequest {
  readonly code: string;
  readonly releaseCode: string;
  readonly requirementCodes: readonly string[];
}

/** 开启响应（code 验收单码回显） */
export interface AcceptanceOpenResponse {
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

/**
 * 开启验收单（201 返回验收单码；403/409 透出领域文案）。
 * requirementCodes 数组字段落入 JSON 对象体（契约真源为对象嵌数组，与裸数组不同）。
 */
export async function acceptanceOpen(
  token: string,
  request: AcceptanceOpenRequest,
): Promise<AcceptanceOpenResponse> {
  return send<AcceptanceOpenResponse>(ACCEPTANCE_OPEN_ENDPOINTS.open, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
