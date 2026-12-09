/**
 * portfolio.api.ts —— 「项目组合总览」接口客户端（FR-M27 前端切片）。
 *
 * 契约真源＝hermitix-orbit PortfolioController：
 *   - GET /api/v1/mgmt/portfolio → 200 {owner, items:[{projectCode,stage,pendingApprovals,openRisks,lastReleaseState}], total}
 *   - GET /api/v1/mgmt/portfolio/{projectCode} → 200 单行 / 409（无权限统一 NOT_FOUND，禁存在性泄露）
 *
 * 字段口径（FR-M27 验收四项）：所处阶段、待审批数、开放风险数、最近发布状态。
 *
 * <p>口径边界（2026-12-08 治理批）：原型 m01-20 表另有「里程碑进度」「健康度」两列，
 * 但 FR-M27 验收未要求，且后端当前无对应真源（里程碑实体无完成态字段）——**禁在前端
 * 编造这两列**。待后端补投影字段后再接。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理，真实目标由
 * HERMITIX_BACKEND_ORIGIN 注入），禁在本文件写绝对地址或端口。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit PortfolioController） */
export const PORTFOLIO_ENDPOINTS = {
  overview: '/api/v1/mgmt/portfolio',
  detail: (projectCode: string) => `/api/v1/mgmt/portfolio/${projectCode}`,
} as const;

/** 组合总览行（后端字段名与原型一致：project/phase/pending/risks/last_release） */
export interface PortfolioRow {
  readonly projectCode: string;
  readonly stage: string;
  readonly pendingApprovals: number;
  readonly openRisks: number;
  readonly lastReleaseState: string;
}

/** 组合总览（FR-M27：owner 视图；total=明细行数恒等由后端保证） */
export interface PortfolioOverview {
  readonly owner: string;
  readonly items: readonly PortfolioRow[];
  readonly total: number;
}

/** 阶段筛选（原型 m01-20：全部阶段／需求基线／设计评审／测试执行／发布验收／复盘） */
export type StageFilter = 'ALL' | string;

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
    let message = '请求失败，请稍后重试';
    try {
      const body = (await response.json()) as { message?: string };
      if (body && typeof body.message === 'string' && body.message.length > 0) {
        message = body.message;
      }
    } catch {
      // 响应体非 JSON 或已损坏：用统一兜底文案
    }
    throw new AuthError(message, response.status);
  }
  return (await response.json()) as T;
}

/** 拉取组合总览（只读投影；无权限项目不出现且不进计数——由后端鉴权保证） */
export async function portfolioOverview(token: string): Promise<PortfolioOverview> {
  const body = await send<{
    owner?: string;
    items?: PortfolioRow[];
    total?: number;
  }>(PORTFOLIO_ENDPOINTS.overview, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
  const items = body.items ?? [];
  return {
    owner: body.owner ?? '',
    items,
    // total 恒等于明细行数（FR-M27「组合计数与逐项目明细一致」——服务端实算，禁前端另算）
    total: typeof body.total === 'number' ? body.total : items.length,
  };
}
/**
 * 下钻取单项目组合视图（与首屏同一只读投影——FR-M27「组合计数与逐项目明细一致」）。
 *
 * <p>口径边界（2026-12-08 治理批）：后端当前只返回四项汇总，**无逐项明细**；
 * 而待办投影 {@code PendingApproval} 不含 projectCode，前端无法可靠按项目反查明细
 * （变更单需经基线二次反查，违背「同一只读投影」且脆弱）。
 * 故抽屉展示单行四项＋跳转「我的审批」，逐项明细待后端补 projectCode 投影后再接——
 * **禁在前端编造明细或等待时长**。
 *
 * <p>无权限或不存在统一 409「对象不存在」（后端禁存在性泄露），前端原样透传。
 */
export async function portfolioDetail(token: string, projectCode: string): Promise<PortfolioRow> {
  const body = await send<{
    projectCode?: string;
    stage?: string;
    pendingApprovals?: number;
    openRisks?: number;
    lastReleaseState?: string;
  }>(PORTFOLIO_ENDPOINTS.detail(projectCode), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
  return {
    projectCode: body.projectCode ?? projectCode,
    stage: body.stage ?? '',
    pendingApprovals: typeof body.pendingApprovals === 'number' ? body.pendingApprovals : 0,
    openRisks: typeof body.openRisks === 'number' ? body.openRisks : 0,
    lastReleaseState: body.lastReleaseState ?? 'NONE',
  };
}
