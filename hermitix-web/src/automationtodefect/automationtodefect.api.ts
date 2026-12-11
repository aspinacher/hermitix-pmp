/**
 * automationtodefect.api.ts —— 「自动化转缺陷」接口客户端（FR-M21 / G132 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit AutomationController：
 *   - POST /api/v1/testing/automation/to-defect {defectCode,specCode,title,projectCode}
 *     → 201 {code,sourceCase} / 409 {message:对象不存在|重复} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：转缺陷需 automation:write（写入留痕）——403 由后端统一拒绝，
 * 前端不本地补偿。projectCode 必填（缺陷提交归属）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit AutomationController） */
export const AUTOMATION_TO_DEFECT_ENDPOINTS = {
  toDefect: '/api/v1/testing/automation/to-defect',
} as const;

/** 转缺陷请求体（defectCode/specCode/title/projectCode 四字段） */
export interface AutomationToDefectRequest {
  readonly defectCode: string;
  readonly specCode: string;
  readonly title: string;
  readonly projectCode: string;
}

/** 转缺陷响应（sourceCase 为来源用例标识——后端关联） */
export interface AutomationToDefectResponse {
  readonly code: string;
  readonly sourceCase: string;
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

/** 自动化执行转缺陷（201 返回缺陷码与来源用例；403/409 透出领域文案） */
export async function automationToDefect(
  token: string,
  request: AutomationToDefectRequest,
): Promise<AutomationToDefectResponse> {
  return send<AutomationToDefectResponse>(AUTOMATION_TO_DEFECT_ENDPOINTS.toDefect, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
