/**
 * members.api.ts —— 项目成员接口客户端（FR-M02 / 原型 m01-07）。
 *
 * 契约真源＝hermitix-orbit OrgController：
 *   - GET  /api/v1/orgs/projects/{code} → 200 {code,name,owner,members:[username],memberDetails:[{username,joinedAt,active,roleCodes}]}
 *   - POST /api/v1/orgs/projects/{code}/members → 201 / 409（成员已在项目中）/ 404（对象不存在）
 *   - POST /api/v1/orgs/projects/{code}/members/{username}/leave → 204 / 409（最后一名负责人不能退出）
 *
 * 字段口径（原型 m01-07 语义映射）：账号→username、加入时间→joinedAt、状态→active、
 * 项目内角色→roleCodes（M02 真源，2026-12-08 治理批：成员角色已带项目维度并补读口）。
 *
 * <p>口径边界（2026-12-08 治理批）：
 *   - 原型表另有「成员姓名」列，但后端只有账号——**禁在前端编造**中文名。
 *   - 「移出」动作禁在前端做乐观删除：移出后该成员空间访问即拒（fail-closed），
 *     必须以服务端返回为准再刷新列表。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理，真实目标由
 * HERMITIX_BACKEND_ORIGIN 注入），禁在本文件写绝对地址或端口。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit OrgController） */
export const MEMBER_ENDPOINTS = {
  space: (code: string) => `/api/v1/orgs/projects/${code}`,
  add: (code: string) => `/api/v1/orgs/projects/${code}/members`,
  leave: (code: string, username: string) =>
    `/api/v1/orgs/projects/${code}/members/${encodeURIComponent(username)}/leave`,
} as const;

/** 成员明细（后端真源透出；joinedAt 为 ISO 时刻字符串） */
export interface MemberDetail {
  readonly username: string;
  readonly joinedAt: string | null;
  readonly active: boolean;
  /** 该成员在**本项目**的有效角色码（M02 真源；无分配为空数组） */
  readonly roleCodes: readonly string[];
}

/** 成员列表视图（成员页专用：含加入时间、在册状态与项目内角色） */
export interface MemberListView {
  readonly code: string;
  readonly name: string;
  readonly owner: string;
  readonly members: readonly MemberDetail[];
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
  if (response.status === 204) {
    return undefined as T;
  }
  return (await response.json()) as T;
}

/**
 * 拉取成员列表（**非成员与不存在统一 404**：禁泄露项目存在性）。
 *
 * <p>成员明细取后端 `memberDetails`（含加入时间、在册状态与项目内角色）；若该字段缺失
 * 则退化为仅账号的空明细（**不编造加入时间、状态与角色**）。
 */
export async function memberList(token: string, code: string): Promise<MemberListView> {
  const body = await send<{
    code?: string;
    name?: string;
    owner?: string;
    members?: string[];
    memberDetails?: Array<{
      username?: string;
      joinedAt?: string | null;
      active?: boolean;
      roleCodes?: string[];
    }>;
  }>(MEMBER_ENDPOINTS.space(code), {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
  const details = body.memberDetails ?? [];
  return {
    code: body.code ?? code,
    name: body.name ?? '',
    owner: body.owner ?? '',
    members:
      details.length > 0
        ? details.map((item) => ({
            username: item.username ?? '',
            joinedAt: typeof item.joinedAt === 'string' ? item.joinedAt : null,
            active: item.active === true,
            roleCodes: item.roleCodes ?? [],
          }))
        : // 无明细真源时仅列账号（joinedAt/active/角色 无真源，禁编造）
          (body.members ?? []).map((username) => ({
            username,
            joinedAt: null,
            active: true,
            roleCodes: [],
          })),
  };
}

/** 添加成员（201；409 成员已在项目中；404 项目不存在） */
export async function addMember(
  token: string,
  code: string,
  username: string,
  roleCode: string,
): Promise<void> {
  await send<void>(MEMBER_ENDPOINTS.add(code), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify({ username, roleCode }),
  });
}

/** 移出成员（204；409 最后一名负责人不能退出；404 成员不存在） */
export async function leaveMember(token: string, code: string, username: string): Promise<void> {
  await send<void>(MEMBER_ENDPOINTS.leave(code, username), {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
  });
}
