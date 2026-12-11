/**
 * defectevidence.api.ts —— 「缺陷证据上传」接口客户端（FR-M13 / G152 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit DefectController：
 *   - POST /api/v1/testing/defects/{code}/evidences {id,fileName,contentRef}
 *     → 201 {id,defect} / 409 {message:对象不存在|重复} / 403 {message:无权限}
 *
 * 权限口径（FR-M02 接口侧）：上传需 defect:write——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit DefectController） */
export const DEFECT_EVIDENCE_ENDPOINTS = {
  attach: (code: string): string => `/api/v1/testing/defects/${encodeURIComponent(code)}/evidences`,
} as const;

/** 上传请求体（id 证据标识；fileName 文件名；contentRef 内容引用） */
export interface DefectEvidenceRequest {
  readonly id: string;
  readonly fileName: string;
  readonly contentRef: string;
}

/** 上传响应（defect 为所属缺陷码） */
export interface DefectEvidenceResponse {
  readonly id: string;
  readonly defect: string;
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

/** 上传缺陷证据（201 返回证据标识与所属缺陷码；403/409 透出领域文案） */
export async function defectEvidenceAttach(
  token: string,
  code: string,
  request: DefectEvidenceRequest,
): Promise<DefectEvidenceResponse> {
  return send<DefectEvidenceResponse>(DEFECT_EVIDENCE_ENDPOINTS.attach(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
