/**
 * casestepcreate.api.ts —— 「用例版本创建」接口客户端（FR-M10 / G140 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit CaseController：
 *   - POST /api/v1/testing/cases/{code}/versions {note,author,steps?}
 *     → 201 {case,version} / 409 {message:对象不存在} / 403 {message:无权限}
 *   （steps 可省略；version 由后端分配序号——前端禁本地生成版本号猜测）
 *
 * 权限口径（FR-M02）：创建版本需 case:write——403 由后端统一拒绝，前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit CaseController） */
export const CASE_STEP_CREATE_ENDPOINTS = {
  create: (code: string): string => `/api/v1/testing/cases/${encodeURIComponent(code)}/versions`,
} as const;

/** 版本项请求体（note 版本备注；author 作者；steps 步骤清单可省略） */
export interface CaseStepCreateRequest {
  readonly note: string;
  readonly author: string;
  readonly steps: readonly CaseStep[] | null;
}

/** 步骤条目（seq 序号；action 操作；expected 预期） */
export interface CaseStep {
  readonly seq: number;
  readonly action: string;
  readonly expected: string;
}

/** 创建响应（version 为后端分配序号——前端禁本地生成版本号猜测） */
export interface CaseStepCreateResponse {
  readonly case_: string;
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

/** 创建用例版本（201 返回后端分配序号；403/409 透出领域文案） */
export async function caseStepCreate(
  token: string,
  code: string,
  request: CaseStepCreateRequest,
): Promise<CaseStepCreateResponse> {
  const data = await send<{ case: string; version: number }>
    (CASE_STEP_CREATE_ENDPOINTS.create(code), {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
      body: JSON.stringify(request),
    });
  return { case_: data.case, version: data.version };
}
