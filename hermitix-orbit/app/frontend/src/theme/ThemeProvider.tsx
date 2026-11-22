import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { ConfigProvider } from 'antd'
import { useLocale } from '../locale/LocaleContext'
import { http } from '../api/http'
import { useAuth } from '../auth/AuthContext'
import {
  DEFAULT_THEME, buildAntdTheme, loadUserTheme, saveUserTheme, themeFromConfig, watchSystemDark,
  type ThemeMode, type ThemeSettings,
} from './theme'

/**
 * **主题上下文**（S-232 P2）：提供当前主题设置与「改了立刻生效」的能力。
 *
 * <p><b>为什么单独一层</b>：主题要作用在**整个应用**（`ConfigProvider` 在入口），
 * 而**设置入口**在用户菜单（深处）——两者需要一个共同的「当前设置」状态。
 * 放在入口的 Provider 里，用户菜单通过 {@link useTheme} 改它 ⇒ 改完立即重渲染。</p>
 *
 * <p><b>生效顺序</b>：**用户覆盖 > 平台默认 > 内置缺省**。
 * 用户覆盖读 {@code localStorage}（按用户 id 隔离 ⇒ 换用户各选各的），
 * 平台默认读 {@code sys_config}（管理员在「基础配置 › 界面」里改）。</p>
 */
interface ThemeContextValue {
  /** 当前生效的设置 */
  settings: ThemeSettings
  /** 改设置（立即生效并持久化到用户覆盖） */
  update(patch: Partial<ThemeSettings>): void
  /** 恢复平台默认（清掉用户覆盖） */
  reset(): void
  /** 当前是否暗色（auto 模式已按系统解析） */
  dark: boolean
}

const ThemeContext = createContext<ThemeContextValue | null>(null)

export function ThemeProvider({ children }: { children: ReactNode }) {
  const { antdLocale } = useLocale()
  const { user } = useAuth()
  const userId = user?.userId
  /** 平台默认（来自 sys_config）。 */
  const [platformTheme, setPlatformTheme] = useState<ThemeSettings>(DEFAULT_THEME)
  /** 用户覆盖（来自 localStorage）。 */
  const [userTheme, setUserTheme] = useState<ThemeSettings | null>(null)

  // 平台默认：登录后拉一次配置
  useEffect(() => {
    if (!user) {
      setPlatformTheme({ ...DEFAULT_THEME })
      return
    }
    http
      .get<Record<string, string>>('/api/v1/system/config')
      .then((config) => setPlatformTheme(themeFromConfig(config)))
      .catch(() => setPlatformTheme({ ...DEFAULT_THEME }))
  }, [user])

  // 用户覆盖：按用户 id 取（换用户 ⇒ 换偏好）
  useEffect(() => {
    setUserTheme(loadUserTheme(userId))
  }, [userId])

  /** 最终设置：用户覆盖优先于平台默认（逐字段覆盖）。 */
  const settings = useMemo<ThemeSettings>(() => {
    if (!userTheme) {
      return platformTheme
    }
    return { ...platformTheme, ...userTheme }
  }, [platformTheme, userTheme])

  const update = useCallback((patch: Partial<ThemeSettings>) => {
    setUserTheme((prev) => {
      // 以**当前生效值**为底（用户没覆盖过的字段继承平台默认）⇒ 改一项不影响其它项
      const base = prev ?? platformTheme
      const next = { ...base, ...patch }
      saveUserTheme(next, userId)
      return next
    })
  }, [platformTheme, userId])

  const reset = useCallback(() => {
    setUserTheme(null)
    saveUserTheme({ ...platformTheme }, userId)
  }, [platformTheme, userId])

  // 「跟随系统」模式：系统明暗变了要跟着变
  const [, forceRefresh] = useState(0)
  useEffect(() => {
    if (settings.mode !== 'auto') {
      return undefined
    }
    return watchSystemDark(() => forceRefresh((n) => n + 1))
  }, [settings.mode])

  const value = useMemo<ThemeContextValue>(() => ({
    settings,
    update,
    reset,
    dark: settings.mode === 'dark' || (settings.mode === 'auto' && isSystemDark()),
  }), [settings, update, reset])

  return (
    <ThemeContext.Provider value={value}>
      {/* antd 的 ConfigProvider：明暗、主色与 **locale（S-87 P1）** 都靠它——组件区自动跟随 */}
      <ConfigProvider locale={antdLocale} button={{ autoInsertSpace: false }} theme={buildAntdTheme(settings)}>
        {children}
      </ConfigProvider>
    </ThemeContext.Provider>
  )
}

/** 系统当前是不是暗色（`auto` 模式的解析依据）。 */
function isSystemDark(): boolean {
  try {
    return window.matchMedia?.('(prefers-color-scheme: dark)').matches ?? false
  } catch {
    return false
  }
}

/** 取主题上下文（必须在 {@link ThemeProvider} 内使用）。 */
export function useTheme(): ThemeContextValue {
  const value = useContext(ThemeContext)
  if (!value) {
    throw new Error('useTheme 必须在 ThemeProvider 内使用')
  }
  return value
}

export type { ThemeMode, ThemeSettings }
