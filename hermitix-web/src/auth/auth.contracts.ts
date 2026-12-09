/**
 * auth.contracts.ts —— 前端认证契约类型（FR-M01 / AUTH-01 切片）。
 *
 * 契约真源＝hermitix-orbit AuthController 三端点：
 *   - POST /api/v1/auth/login  → 200 {token, username, expiresAt} / 401 {message}
 *   - POST /api/v1/auth/logout → 204（服务端撤销会话）
 *   - GET  /api/v1/auth/session → 200 {username, expiresAt} / 401 {message}
 *
 * 反硬编码纪律：端点路径是**接口契约**（相对路径走 dev/preview 代理，真实目标由
 * HERMITIX_BACKEND_ORIGIN 注入），禁在本文件写绝对地址或端口。
 */

/** 登录请求体（账号＋口令＋动态口令） */
export interface LoginCredentials {
  readonly username: string;
  readonly password: string;
  readonly totp: string;
}

/** 登录成功响应 */
export interface LoginResponse {
  readonly token: string;
  readonly username: string;
  readonly expiresAt: string;
}

/** 会话自检响应 */
export interface SessionResponse {
  readonly username: string;
  readonly expiresAt: string;
}

/**
 * 认证失败（401）：统一消息（后端已做防枚举——禁区分账号不存在/口令错/动态口令错）。
 * 网络异常与 401 分开建模：前者是「服务不可达」，后者是「凭据无效」，处置不同。
 */
export class AuthError extends Error {
  readonly status: number;

  constructor(message: string, status: number) {
    super(message);
    this.name = 'AuthError';
    this.status = status;
  }
}

/** 网络不可达（fetch 抛错）——与 401 区分，UI 提示不同 */
export class AuthNetworkError extends Error {
  readonly cause?: unknown;

  constructor(message: string, cause?: unknown) {
    super(message);
    this.name = 'AuthNetworkError';
    this.cause = cause;
  }
}
