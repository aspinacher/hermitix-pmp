/**
 * approvaldecide.api.ts —— 「审批决定」接口客户端（FR-M28 / G137）。
 *
 * 契约真源＝hermitix-orbit ApprovalCenterController：
 *   - POST /api/v1/mgmt/approvals/approve {source,code}
 *   - POST /api/v1/mgmt/approvals/reject  {source,code,reason}
 *     → 200 {source,code,action,auditId} / 409 {message:对象不存在|已决禁再批|驳回需意见}
 *     / 403 {message:无权限} / 401 {message:未认证}
 *
 * 权限口径（FR-M02）：决定需 **approval:write**（2026-12-08 治理批补齐——原实现仅认证
 * 判定缺功能权限点，违反 FR-M02 路由/按钮/接口/导出四方拒绝统一依据铁律）。
 * **reason** 驳回必填（后端领域守卫拒绝空意见——禁本地编造必填语义）。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit ApprovalCenterController） */
export const APPROVAL_DECIDE_ENDPOINTS = {
  approve: '/api/v1/mgmt/approvals/approve',
  reject: '/api/v1/mgmt/approvals/reject',
} as const;

/** 决定请求体（source 来源域；code 事项码；reason 驳回意见——驳回必填） */
export interface ApprovalDecideRequest {
  readonly source: string;
  readonly code: string;
  readonly reason: string;
}

/** 决定响应（action 为 APPROVED/REJECTED；auditId 为审计留痕标识） */
export interface ApprovalDecideResponse {
  readonly source: string;
  readonly code: string;
  readonly action: string;
  readonly auditId: string;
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

/** 批准审批事项（200 返回审计留痕；403/409 透出领域文案） */
export async function approvalApprove(
  token: string,
  request: ApprovalDecideRequest,
): Promise<ApprovalDecideResponse> {
  return send<ApprovalDecideResponse>(APPROVAL_DECIDE_ENDPOINTS.approve, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}

/** 驳回审批事项（reason 必填——后端领域守卫拒绝空意见；200 返回审计留痕） */
export async function approvalReject(
  token: string,
  request: ApprovalDecideRequest,
): Promise<ApprovalDecideResponse> {
  return send<ApprovalDecideResponse>(APPROVAL_DECIDE_ENDPOINTS.reject, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}
