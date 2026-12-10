/**
 * defectsubmit.api.ts —— 「缺陷提交」接口客户端（FR-M11 / G98 CRUD 批次首例）。
 *
 * 契约真源＝hermitix-orbit DefectController：
 *   - POST /api/v1/testing/defects {code,title,severity,projectCode}
 *     → 201 缺陷行 / 409 {message:对象不存在|重复} / 403 {message:无权限}
 *
 * 归属口径（FR-M27）：projectCode 必填——缺失/无权限由后端 403（项目视图判定 null-safe）
 * 与 409 领域守卫拒绝，前端透出领域文案禁本地编造。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit DefectController） */
export const DEFECT_SUBMIT_ENDPOINTS = {
  submit: '/api/v1/testing/defects',
} as const;

/** 提交请求体（code/title/severity/projectCode 四字段——projectCode 必填） */
export interface DefectSubmitRequest {
  readonly code: string;
  readonly title: string;
  readonly severity: string;
  readonly projectCode: string;
}

/** 提交响应（缺陷行——后端 row() 真源） */
export interface DefectSubmitResponse {
  readonly code: string;
  readonly title: string;
  readonly severity: string;
  readonly projectCode: string | null;
  readonly status: string;
  readonly sourceCase: string | null;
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

/** 提交缺陷（201 返回缺陷行；403/409 透出领域文案） */
export async function defectSubmit(
  token: string,
  request: DefectSubmitRequest,
): Promise<DefectSubmitResponse> {
  return send<DefectSubmitResponse>(DEFECT_SUBMIT_ENDPOINTS.submit, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
