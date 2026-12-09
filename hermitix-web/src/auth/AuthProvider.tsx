/**
 * AuthProvider.tsx —— 会话状态提供者（FR-M01 / AUTH-01 切片）。
 *
 * 状态机：
 *   checking（启动自检中）→ anonymous（无令牌/自检 401）→ authenticated（自检通过）
 *
 * 关键口径：
 *   - 启动时以**服务端自检**（GET /auth/session）确认令牌有效性——本地有令牌不等于
 *     已登录（服务端会话可能已过期或被撤销），禁信任本地存储直接放行。
 *   - 自检 401 → 清除本地令牌（服务端已失效的令牌留着无意义）并按未登录处理。
 *   - 网络不可达 → 保持 checking 的失败态并提示，禁把「服务不可达」误判为「未登录」
 *     （否则用户会被无故踢到登录页，且掩盖真实故障）。
 *   - 登出：先调服务端撤销，再清本地；服务端撤销失败时仍清本地并提示（禁假装服务端
 *     会话已撤销），但**如实告知**用户。
 */

import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react';
import { AuthError, AuthNetworkError, type LoginCredentials } from './auth.contracts';
import * as authApi from './auth.api';
import { createSessionStore, type SessionStore } from './session.store';

export type AuthStatus = 'checking' | 'anonymous' | 'authenticated';

export interface AuthState {
  readonly status: AuthStatus;
  readonly username: string | null;
  readonly error: string | null;
  /**
   * 当前会话令牌（业务 API 客户端调用凭据）。
   *
   * <p>口径：只在认证态存在；由 AuthProvider 统一持有，页面经 useAuth() 读取，
   * 禁各页面自读 sessionStorage（那会形成多处读取同一事实的旁路）。
   */
  readonly token: string | null;
  login(request: LoginCredentials): Promise<void>;
  logout(): Promise<void>;
  clearError(): void;
}

const AuthContext = createContext<AuthState | null>(null);

export interface AuthProviderProps {
  readonly children: ReactNode;
  /** 会话存储可注入（测试用内存实现）；默认浏览器 sessionStorage */
  readonly store?: SessionStore;
}

export function AuthProvider({ children, store }: AuthProviderProps): React.JSX.Element {
  const sessionStore = useMemo(() => store ?? createSessionStore(), [store]);
  const [status, setStatus] = useState<AuthStatus>('checking');
  const [username, setUsername] = useState<string | null>(null);
  const [token, setToken] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  // 启动自检：本地令牌存在才问服务端，避免无谓请求
  useEffect(() => {
    let cancelled = false;
    const token = sessionStore.load();
    if (!token) {
      setStatus('anonymous');
      return () => {
        cancelled = true;
      };
    }
    authApi
      .session(token)
      .then((info) => {
        if (cancelled) {
          return;
        }
        setUsername(info.username);
        setToken(token);
        setStatus('authenticated');
      })
      .catch((cause: unknown) => {
        if (cancelled) {
          return;
        }
        if (cause instanceof AuthError && cause.status === 401) {
          // 服务端判定会话失效：清本地令牌并按未登录处理
          try {
            sessionStore.clear();
          } catch {
            // 存储不可用不影响「服务端已失效」的判定，保留本地残值也无害
          }
          setToken(null);
          setUsername(null);
          setStatus('anonymous');
          return;
        }
        // 服务不可达：不等同于未登录，保留令牌并如实提示
        setError(cause instanceof AuthNetworkError ? cause.message : '会话自检失败，请稍后重试');
        setStatus('anonymous');
      });
    return () => {
      cancelled = true;
    };
  }, [sessionStore]);

  const login = useCallback(
    async (request: LoginCredentials) => {
      setError(null);
      try {
        const result = await authApi.login(request);
        sessionStore.save(result.token);
        setUsername(result.username);
        setToken(result.token);
        setStatus('authenticated');
      } catch (cause: unknown) {
        if (cause instanceof AuthError) {
          setError(cause.message);
        } else if (cause instanceof AuthNetworkError) {
          setError(cause.message);
        } else {
          setError('登录失败，请稍后重试');
        }
        setStatus('anonymous');
        throw cause;
      }
    },
    [sessionStore],
  );

  const logout = useCallback(async () => {
    setError(null);
    const token = sessionStore.load();
    if (!token) {
      setToken(null);
      setUsername(null);
      setStatus('anonymous');
      return;
    }
    try {
      await authApi.logout(token);
      sessionStore.clear();
      setToken(null);
      setUsername(null);
      setStatus('anonymous');
    } catch (cause: unknown) {
      // 服务端撤销失败：本地令牌仍清除（禁让失效令牌继续可用），但如实告知用户
      try {
        sessionStore.clear();
      } catch {
        // 存储不可用：状态仍置为未登录
      }
      setToken(null);
      setUsername(null);
      setStatus('anonymous');
      setError(
        cause instanceof AuthNetworkError || cause instanceof AuthError
          ? `登出未完全生效：${cause.message}`
          : '登出未完全生效，请稍后重试',
      );
    }
  }, [sessionStore]);

  const clearError = useCallback(() => setError(null), []);

  const value = useMemo<AuthState>(
    () => ({ status, username, token, error, login, logout, clearError }),
    [status, username, token, error, login, logout, clearError],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

/** 读取会话状态；未在 Provider 内使用即显式抛错（禁静默返回默认态） */
export function useAuth(): AuthState {
  const value = useContext(AuthContext);
  if (!value) {
    throw new Error('useAuth 必须在 AuthProvider 内使用');
  }
  return value;
}
