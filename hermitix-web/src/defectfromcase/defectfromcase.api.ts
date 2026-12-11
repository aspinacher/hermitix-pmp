/**
 * defectfromcase.api.ts —— 「用例转缺陷」接口客户端（FR-M13 / G153 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit DefectController：
 *   - POST /api/v1/testing/defects/from-case {code,sourceCase,title,projectCode,severity}
 *     → 201 {…row…} / 409 {message:对象不存在|重复} / 403 {message:无权限}
 *
 * 权限口径（FR-M02 接口侧）：转换需 defect:write——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit DefectController） */
export const DEFECT_FROM_CASE_ENDPOINTS = {
  fromCase: '/api/v1/testing/defects/from-case',
} as const;

/** 转换请求体（code 缺陷码；sourceCase 来源用例；title 标题；projectCode 项目码；severity 严重度） */
export interface DefectFromCaseRequest {
  readonly code: string;
  readonly sourceCase: string;
  readonly title: string;
  readonly projectCode: string;
  readonly severity: string;
}

/** 转换响应（后端 row 投影——severity/code/status 等以后端返字段为准） */
export interface DefectFromCaseResponse {
  readonly code: string;
  readonly title: string;
  readonly severity: string;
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

/** 用例转缺陷（201 返回后端 row 投影；403/409 透出领域文案） */
export async function defectFromCase(
  token: string,
  request: DefectFromCaseRequest,
): Promise<DefectFromCaseResponse> {
  return send<DefectFromCaseResponse>(DEFECT_FROM_CASE_ENDPOINTS.fromCase, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
