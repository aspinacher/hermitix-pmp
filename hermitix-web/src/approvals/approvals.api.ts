/**
 * approvals.api.ts —— 「我的审批」接口客户端（FR-M28 / AUTH-02 前端切片）。
 *
 * 契约真源＝hermitix-orbit ApprovalCenterController：
 *   - GET  /api/v1/mgmt/approvals      → 200 {items:[{source,code,kind,summary,applicant}], total}
 *   - POST /api/v1/mgmt/approvals/approve → 200 {source,code,action,auditId}
 *   - POST /api/v1/mgmt/approvals/reject  → 200 {source,code,action,auditId}
 *
 * 字段口径（原型 m01-21 ↔ 后端 API 的语义映射，见 `mapPending`）：
 *   原型 apvNo   → 后端 code     （审批对象编号）
 *   原型 apvType → 后端 kind     （审批类型：设计基线评审／变更请求／发布放行）
 *   原型 objectRef → 后端 summary（审批对象摘要）
 *   原型 domain → 后端 source   （来源域代号：DESIGN／CHANGE／RELEASE）
 *   原型 applicant → 后端 applicant（发起人）
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理，真实目标由
 * HERMITIX_BACKEND_ORIGIN 注入），禁在本文件写绝对地址或端口。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit ApprovalCenterController） */
export const APPROVAL_ENDPOINTS = {
  pending: '/api/v1/mgmt/approvals',
  approve: '/api/v1/mgmt/approvals/approve',
  reject: '/api/v1/mgmt/approvals/reject',
} as const;

/** 后端待办项原始形状（字段名与原型不同，映射见 mapPending） */
export interface PendingApprovalRaw {
  readonly source: string;
  readonly code: string;
  readonly kind: string;
  readonly summary: string | null;
  readonly applicant: string | null;
  /** 项目维度（后端投影；无真源的来源为 null——禁前端编造） */
  readonly projectCode: string | null;
  /** 等待小时（后端按提交时刻派生；无真源为 null） */
  readonly waitingHours: number | null;
}

/** 页面使用的待办项（原型 m01-21 语义） */
export interface PendingApproval {
  /** 审批对象编号（原型 apvNo） */
  readonly approvalNo: string;
  /** 审批类型（原型 apvType） */
  readonly approvalType: string;
  /** 审批对象摘要（原型 objectRef） */
  readonly objectRef: string;
  /** 来源域代号（原型 domain；DESIGN／CHANGE／RELEASE） */
  readonly domain: string;
  /** 发起人（原型 applicant；后端可为空） */
  readonly applicant: string | null;
  /** 审批动作所用的来源标识（与 domain 同值，后端动作接口按此定位） */
  readonly source: string;
  /** 项目维度（解锁组合总览下钻逐项明细；无真源为 null） */
  readonly projectCode: string | null;
  /** 等待小时（无真源为 null——禁编造等待时长） */
  readonly waitingHours: number | null;
}

/** 审批动作结果 */
export interface ApprovalActionResult {
  readonly source: string;
  readonly code: string;
  readonly action: string;
  readonly auditId: string | null;
}

/** 审批类型筛选（全部／按来源域；原型筛选为「全部／立项审批／变更审批／发布放行」） */
export type ApprovalFilter = 'ALL' | 'DESIGN' | 'CHANGE' | 'RELEASE';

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

/** 待办项语义映射（后端字段 → 原型字段；null 安全，不伪造数值） */
export function mapPending(raw: PendingApprovalRaw): PendingApproval {
  return {
    approvalNo: raw.code,
    approvalType: raw.kind,
    objectRef: raw.summary ?? '',
    domain: raw.source,
    applicant: raw.applicant,
    source: raw.source,
    // 项目维度与等待时长（后端投影；无真源为 null——禁前端编造）
    projectCode: raw.projectCode ?? null,
    waitingHours: typeof raw.waitingHours === 'number' ? raw.waitingHours : null,
  };
}

/** 拉取待办列表 */
export async function pendingApprovals(token: string): Promise<PendingApproval[]> {
  const body = await send<{ items?: PendingApprovalRaw[] }>(APPROVAL_ENDPOINTS.pending, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
  return (body.items ?? []).map(mapPending);
}

/** 通过（放行）；已决事项后端返回 409（ALREADY_DECIDED） */
export async function approve(token: string, source: string, code: string): Promise<ApprovalActionResult> {
  return send<ApprovalActionResult>(APPROVAL_ENDPOINTS.approve, {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${token}`,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({ source, code }),
  });
}

/** 驳回（意见必填——前端先校验，后端亦守 REJECT_REQUIRES_REASON） */
export async function reject(
  token: string,
  source: string,
  code: string,
  reason: string,
): Promise<ApprovalActionResult> {
  return send<ApprovalActionResult>(APPROVAL_ENDPOINTS.reject, {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${token}`,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({ source, code, reason }),
  });
}
