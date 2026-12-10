/**
 * automationspec.api.ts —— 「自动化规格保存」接口客户端（FR-M21 / G109 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit AutomationController：
 *   - POST /api/v1/testing/automation/specs {code,framework,script,projectCode}
 *     → 201 {code,version} / 409 {message:对象不存在|重复} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：维护脚本需 automation:write（写入留痕，项目视图判定在后端 null-safe）
 * ——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit AutomationController） */
export const AUTOMATION_SPEC_ENDPOINTS = {
  save: '/api/v1/testing/automation/specs',
} as const;

/** 保存请求体（code/framework/script/projectCode 四字段——projectCode 必填） */
export interface AutomationSpecRequest {
  readonly code: string;
  readonly framework: string;
  readonly script: string;
  readonly projectCode: string;
}

/** 保存响应（version 为新版本号——同码保存＝升版语义） */
export interface AutomationSpecResponse {
  readonly code: string;
  readonly version: number;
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

/** 保存自动化规格（201 返回新版本号；403/409 透出领域文案） */
export async function automationSpecSave(
  token: string,
  request: AutomationSpecRequest,
): Promise<AutomationSpecResponse> {
  return send<AutomationSpecResponse>(AUTOMATION_SPEC_ENDPOINTS.save, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
