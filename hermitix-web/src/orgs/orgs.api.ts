/**
 * orgs.api.ts —— 项目/组织接口客户端（FR-M01 / M01 项目管理）。
 *
 * 契约真源＝hermitix-orbit OrgController：
 *   - GET  /api/v1/orgs/projects[?org=<orgCode>] → 200 {items:[{code,orgCode,name,owner,status,memberCount}], total}
 *   - GET  /api/v1/orgs/projects/{code} → 200 {code,name,owner,members:[username]} / 404（非成员与不存在同款）
 *   - POST /api/v1/orgs/projects → 201 {code,name,owner} / 409（组织不存在或编码占用）
 *
 * 字段口径（原型 m01-05 语义映射）：项目名→name、编号→code、组织→orgCode、负责人→owner、
 * 成员数→memberCount、状态→status。
 *
 * <p>口径边界（2026-12-08 治理批）：原型表另有「创建时间」列，但后端 `Project` 记录
 * **无 createdAt 字段**——**禁在前端编造日期**，该列待后端补真源后再接。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理，真实目标由
 * HERMITIX_BACKEND_ORIGIN 注入），禁在本文件写绝对地址或端口。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit OrgController） */
export const ORG_ENDPOINTS = {
  projects: '/api/v1/orgs/projects',
  project: (code: string) => `/api/v1/orgs/projects/${code}`,
} as const;

/** 项目行（后端字段名与原型一致：name/code/org/owner/members/status） */
export interface ProjectRow {
  readonly code: string;
  readonly orgCode: string;
  readonly name: string;
  readonly owner: string;
  readonly status: string;
  readonly memberCount: number;
}

/** 项目空间视图（成员清单；非成员与不存在统一 404） */
export interface ProjectSpace {
  readonly code: string;
  readonly name: string;
  readonly owner: string;
  readonly members: readonly string[];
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

/**
 * 拉取可见项目列表（**条目裁剪**：后端按成员身份过滤，非成员项目不出现且不进计数——
 * fail-closed，前端不自行过滤也不补偿计数）。
 */
export async function visibleProjects(token: string, orgCode?: string): Promise<ProjectRow[]> {
  const query = orgCode ? `?org=${encodeURIComponent(orgCode)}` : '';
  const body = await send<{ items?: ProjectRow[] }>(`${ORG_ENDPOINTS.projects}${query}`, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
  return (body.items ?? []).map((row) => ({
    code: row.code,
    orgCode: row.orgCode,
    name: row.name,
    owner: row.owner,
    status: row.status,
    memberCount: typeof row.memberCount === 'number' ? row.memberCount : 0,
  }));
}

/** 拉取项目空间视图（成员清单）；非成员与不存在统一 404（禁存在性泄露） */
export async function projectSpace(token: string, code: string): Promise<ProjectSpace> {
  const body = await send<{
    code?: string;
    name?: string;
    owner?: string;
    members?: string[];
  }>(ORG_ENDPOINTS.project(code), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
  return {
    code: body.code ?? code,
    name: body.name ?? '',
    owner: body.owner ?? '',
    members: body.members ?? [],
  };
}
