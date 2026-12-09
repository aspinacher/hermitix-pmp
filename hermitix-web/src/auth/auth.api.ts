/**
 * auth.api.ts —— 认证接口客户端（FR-M01 / AUTH-01 切片）。
 *
 * 口径：
 *   - 一律相对路径（走 dev/preview 代理，真实后端由 HERMITIX_BACKEND_ORIGIN 注入），
 *     禁写绝对地址与端口（反硬编码纪律）。
 *   - 401 统一抛 AuthError（消息取服务端统一文案，禁自行拼装差异文案）；网络不可达
 *     抛 AuthNetworkError——两者处置不同，不混为一类。
 *   - logout 成功（204）即视为服务端会话已撤销；失败同样显式抛错（禁假装已登出）。
 */

import {
  AuthError,
  AuthNetworkError,
  type LoginCredentials,
  type LoginResponse,
  type SessionResponse,
} from './auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit AuthController） */
export const AUTH_ENDPOINTS = {
  login: '/api/v1/auth/login',
  logout: '/api/v1/auth/logout',
  session: '/api/v1/auth/session',
} as const;

async function readErrorMessage(response: Response, fallback: string): Promise<string> {
  try {
    const body = (await response.json()) as { message?: string };
    if (body && typeof body.message === 'string' && body.message.length > 0) {
      return body.message;
    }
  } catch {
    // 响应体非 JSON 或已损坏：用统一兜底文案（不把解析失败伪装成业务消息）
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
  if (response.status === 204) {
    return undefined as T;
  }
  return (await response.json()) as T;
}

/** 登录：成功返回令牌与用户；失败抛 AuthError（401 统一文案） */
export async function login(request: LoginCredentials): Promise<LoginResponse> {
  return send<LoginResponse>(AUTH_ENDPOINTS.login, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}

/** 登出：服务端撤销会话（204）；失败显式抛错，禁假装已登出 */
export async function logout(token: string): Promise<void> {
  await send<void>(AUTH_ENDPOINTS.logout, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
  });
}

/** 会话自检：有效返回会话信息；无效抛 AuthError(401) */
export async function session(token: string): Promise<SessionResponse> {
  return send<SessionResponse>(AUTH_ENDPOINTS.session, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
}
