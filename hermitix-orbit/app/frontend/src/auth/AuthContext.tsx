import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { http, setAccessToken, setUnauthorizedHandler, TOKEN_KEY } from '../api/http'
import type { CurrentUser } from '../api/types'

/**
 * 认证上下文。
 *
 * <p>负责登录/登出、当前用户（含权限点）与「是否拥有某权限点」的判断；令牌同时交给 http 客户端，
 * 使宿主与插件页面共用同一套鉴权。</p>
 *
 * <p><b>令牌存放的取舍</b>：放在 `sessionStorage`，刷新页面不用重新登录，但会被同源 XSS 读到；
 * 更稳妥的是刷新令牌走 httpOnly Cookie（需后端配合，当前未实现）——已知限制。</p>
 */

/** 本人可自助修改的资料字段 */
export interface ProfileInput {
  nickname?: string
  email?: string
  phone?: string
  department?: string
  avatar?: string
}

interface AuthContextValue {
  user: CurrentUser | null
  /** 启动时是否已完成「读令牌 → 拉当前用户」的判定 */
  ready: boolean
  /** 是否平台管理员（内核锚定的 ADMIN 角色；零插件时由内核兜底授予） */
  isAdmin: boolean
  /** 登录；用户启用二步验证时先返回 `{totpRequired:true}`，带 `totpCode` 再登一次 */
  login(username: string, password: string, totpCode?: string): Promise<{ totpRequired?: boolean }>
  /** 注册：首个用户即管理员；成功后直接登录。 */
  register(username: string, password: string, nickname?: string): Promise<void>
  /** SSO 登录：拿到后端铸造的令牌后落库并拉当前用户（OAuth/SAML 回跳、LDAP 都用） */
  loginWithToken(token: string): Promise<void>
  /** 更新本人资料（昵称/邮箱/手机/部门/头像） */
  updateProfile(values: ProfileInput): Promise<void>
  logout(): void
  hasPermission(code: string): boolean
  /**
   * 设置**当前项目**里项目角色带来的额外权限点（由 `ProjectContext` 在切工作空间后写入）。
   *
   * <p>有效权限 = 系统角色的权限点 ∪ 项目角色的权限点，所以这里并入后 {@link hasPermission}
   * 才能反映「我在这个项目里能不能改」。切到别的项目 / 清空项目时传空数组。</p>
   */
  setProjectPermissions(codes: string[]): void
}

const AuthContext = createContext<AuthContextValue | null>(null)

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<CurrentUser | null>(null)
  const [ready, setReady] = useState(false)
  /** 当前项目里项目角色带来的额外权限点（见 hasPermission） */
  const [projectPermissions, setProjectPermissionsState] = useState<string[]>([])

  const logout = useCallback(() => {
    sessionStorage.removeItem(TOKEN_KEY)
    setAccessToken(null)
    setUser(null)
    setProjectPermissionsState([])
  }, [])

  // 未认证（401）时自动登出：由 http 客户端在解包响应时触发
  useEffect(() => {
    setUnauthorizedHandler(logout)
    return () => setUnauthorizedHandler(null)
  }, [logout])

  // 启动：恢复令牌并拉取当前用户（含权限点）
  useEffect(() => {
    const saved = sessionStorage.getItem(TOKEN_KEY)
    if (!saved) {
      setReady(true)
      return
    }
    setAccessToken(saved)
    http
      .get<CurrentUser>('/api/v1/auth/me')
      .then(setUser)
      .catch(() => logout())
      .finally(() => setReady(true))
  }, [logout])

  const login = useCallback(async (username: string, password: string, totpCode?: string) => {
    const result = await http.post<{ accessToken?: string; totpRequired?: boolean }>(
      '/api/v1/auth/login', { username, password, ...(totpCode ? { totpCode } : {}) })
    // 二步验证（H-5）：口令对但还差一次性验证码——先不落令牌，等前端补码再登
    if (result?.totpRequired) {
      return { totpRequired: true }
    }
    const token = result.accessToken as string
    sessionStorage.setItem(TOKEN_KEY, token)
    setAccessToken(token)
    setUser(await http.get<CurrentUser>('/api/v1/auth/me'))
    return {}
  }, [])

  const register = useCallback(async (username: string, password: string, nickname?: string) => {
    const tokens = await http.post<{ accessToken: string }>('/api/v1/auth/register', {
      username,
      password,
      nickname,
    })
    sessionStorage.setItem(TOKEN_KEY, tokens.accessToken)
    setAccessToken(tokens.accessToken)
    setUser(await http.get<CurrentUser>('/api/v1/auth/me'))
  }, [])

  const updateProfile = useCallback(async (values: ProfileInput) => {
    setUser(await http.put<CurrentUser>('/api/v1/auth/profile', values))
  }, [])

  /** SSO 登录：令牌已由后端铸造——落库、交给 http、拉当前用户（与密码登录的后半段同源）。 */
  const loginWithToken = useCallback(async (token: string) => {
    sessionStorage.setItem(TOKEN_KEY, token)
    setAccessToken(token)
    setUser(await http.get<CurrentUser>('/api/v1/auth/me'))
  }, [])

  const isAdmin = user?.roles?.includes('ADMIN') === true

  const setProjectPermissions = useCallback((codes: string[]) => {
    setProjectPermissionsState(codes ?? [])
  }, [])

  const hasPermission = useCallback(
    (code: string) => isAdmin
      || user?.permissions?.includes(code) === true
      || projectPermissions.includes(code),
    [isAdmin, user, projectPermissions],
  )

  const value = useMemo<AuthContextValue>(
    () => ({ user, ready, isAdmin, login, register, loginWithToken, updateProfile, logout, hasPermission, setProjectPermissions }),
    [user, ready, isAdmin, login, register, loginWithToken, updateProfile, logout, hasPermission, setProjectPermissions],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

/** 取认证上下文；必须在 AuthProvider 内使用 */
export function useAuth(): AuthContextValue {
  const value = useContext(AuthContext)
  if (!value) {
    throw new Error('useAuth 必须在 AuthProvider 内使用')
  }
  return value
}
