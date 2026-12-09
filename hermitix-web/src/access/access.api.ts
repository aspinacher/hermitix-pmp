/**
 * access.api.ts —— 权限与授权接口客户端（FR-M02 / 原型 m02-03「我的权限」）。
 *
 * 契约真源＝hermitix-orbit AccessController：
 *   - GET  /api/v1/access/my-permissions[?project=<projectCode>] → 200 {items:[{permission,module,action,scope,viaRole}], consistentWithCatalog}
 *   - GET  /api/v1/access/catalog[?keyword=] → 200 {items:[{code,module,action,scopeLabel,description}], total}
 *   - POST /api/v1/access/authorize → 200 {allowed,scope,message} / 403（无权限统一文案）
 *
 * 口径（2026-12-08 治理批）：
 *   - 不传 project＝**全量自证视图**（该账号在所有项目的分配＋全局分配）；
 *     传 project＝**项目视图**（该项目分配＋全局分配，禁跨项目可见）。
 *   - `consistentWithCatalog`＝目录与我的权限一致性（FR-M02 验收点①：目录真源归一）。
 *   - 后端**无自证时间戳**字段——页面若显示时间只能用客户端查询时刻并明确标注，
 *     禁冒充服务端自证时间。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理，真实目标由
 * HERMITIX_BACKEND_ORIGIN 注入），禁在本文件写绝对地址或端口。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit AccessController） */
export const ACCESS_ENDPOINTS = {
  myPermissions: '/api/v1/access/my-permissions',
  catalog: '/api/v1/access/catalog',
  authorize: '/api/v1/access/authorize',
} as const;

/** 生效权限条目（后端字段名与原型一致：permission/module/action/scope/viaRole） */
export interface EffectivePermissionRow {
  readonly permission: string;
  readonly module: string;
  readonly action: string;
  readonly scope: string;
  readonly viaRole: string;
}

/** 我的权限自证视图 */
export interface MyPermissionsView {
  readonly items: readonly EffectivePermissionRow[];
  /** 目录与我的权限一致（FR-M02 验收点①） */
  readonly consistentWithCatalog: boolean;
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
 * 拉取我的权限自证视图。
 *
 * <p>`projectCode` 为空＝全量视图（所有项目分配＋全局分配）；非空＝项目视图
 * （该项目分配＋全局分配，禁跨项目可见）。
 */
export async function myPermissions(
  token: string,
  projectCode?: string,
): Promise<MyPermissionsView> {
  const query = projectCode ? `?project=${encodeURIComponent(projectCode)}` : '';
  const body = await send<{
    items?: EffectivePermissionRow[];
    consistentWithCatalog?: boolean;
  }>(`${ACCESS_ENDPOINTS.myPermissions}${query}`, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
  return {
    items: body.items ?? [],
    consistentWithCatalog: body.consistentWithCatalog === true,
  };
}
