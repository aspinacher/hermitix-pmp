/**
 * **主题**（S-232 P2）：白天 / 黑夜（跟随系统）+ 多主题色。
 *
 * <p>主题＝「**算法 × 令牌**」两层：
 * - **算法**（algorithm）：亮色 / 暗色 / 紧凑——antd 内置，一行切换；
 * - **令牌**（token）：主色、圆角等——antd 内置，一行换色。
 *
 * <p>为什么这样分：antd 的 `ConfigProvider` 收一个 `theme` 对象，
 * `theme.algorithm` 决定**整体明暗**，`theme.token` 决定**具体色值**——
 * 两者正交，组合起来就是「暗色 + 紫色主色」这类搭配。</p>
 *
 * <p><b>配置来源有两层</b>（同 S-87 多语言的「平台默认 + 用户覆盖」口径）：
 * - **平台默认**：{@code sys_config} 的 {@code ui.theme.mode} / {@code ui.theme.primary}；
 * - **用户覆盖**：每个用户自己的选择（存 {@code localStorage}，按用户 id 隔离）。
 *
 * <p><b>为什么用户覆盖存 localStorage 而不是库里</b>：用户级 UI 偏好现状是
 * 「一半 localStorage、一半库里」（左栏折叠态、列设置、工作空间都在 localStorage），
 * 而**库里**只有 avatar 与通知偏好。主题是纯 UI 偏好 ⇒ 与既有的 UI 偏好同处更一致，
 * 且**不必为它改表**（{@code sys_user} 没有偏好列）。</p>
 */
import { theme as antdTheme } from 'antd'
import type { ThemeConfig } from 'antd'

/** 明暗模式：亮色 / 暗色 / 跟随系统。 */
export type ThemeMode = 'light' | 'dark' | 'auto'

/** 主题配置（一份完整的设置）。 */
export interface ThemeSettings {
  /** 明暗模式 */
  mode: ThemeMode
  /** 主色（antd 的 colorPrimary）；空 = 用 antd 默认蓝 */
  primary: string
  /** 紧凑模式（antd 的 compact 算法） */
  compact: boolean
  /** 圆角（antd 的 borderRadius）；空 = 用 antd 默认 */
  radius?: number
}

/** 缺省主题：亮色、antd 默认主色、不紧凑。 */
export const DEFAULT_THEME: ThemeSettings = {
  mode: 'light',
  primary: '',
  compact: false,
}

/** 存储键前缀（与 `hermitix-orbit.token` / `hermitix-orbit.workspace` 同族）。 */
const STORAGE_KEY = 'hermitix-orbit.theme'

/** 平台配置键（`sys_config`）：管理员在「基础配置 › 界面」里改。 */
export const THEME_CONFIG_KEYS = {
  mode: 'ui.theme.mode',
  primary: 'ui.theme.primary',
  compact: 'ui.theme.compact',
  radius: 'ui.theme.radius',
}

/** 平台默认配置（`sys_config` → 主题设置）。 */
export function themeFromConfig(config: Record<string, string> | undefined): ThemeSettings {
  if (!config) {
    return { ...DEFAULT_THEME }
  }
  const mode = config[THEME_CONFIG_KEYS.mode]
  const primary = config[THEME_CONFIG_KEYS.primary]
  const compact = config[THEME_CONFIG_KEYS.compact]
  const radius = config[THEME_CONFIG_KEYS.radius]
  return {
    mode: mode === 'dark' || mode === 'auto' ? mode : 'light',
    primary: primary?.trim() ?? '',
    compact: compact === 'true',
    radius: radius ? Number(radius) || undefined : undefined,
  }
}

/** 用户覆盖的存储键（含用户 id ⇒ 换用户各选各的）。 */
function storageKey(userId?: number): string {
  return `${STORAGE_KEY}.${userId ?? 'anonymous'}`
}

/**
 * 读用户覆盖（没有则返回 null）。
 *
 * <p>存储里的坏数据**当作没有**（不抛）——偏好坏了不该让整个页面起不来。</p>
 */
export function loadUserTheme(userId?: number): ThemeSettings | null {
  try {
    const raw = localStorage.getItem(storageKey(userId))
    if (!raw) {
      return null
    }
    const parsed = JSON.parse(raw) as Partial<ThemeSettings>
    if (!parsed || typeof parsed !== 'object') {
      return null
    }
    return {
      mode: parsed.mode === 'dark' || parsed.mode === 'auto' || parsed.mode === 'light'
        ? parsed.mode : 'light',
      primary: typeof parsed.primary === 'string' ? parsed.primary : '',
      compact: parsed.compact === true,
      radius: typeof parsed.radius === 'number' ? parsed.radius : undefined,
    }
  } catch {
    return null
  }
}

/** 写用户覆盖（存不下时静默——隐私模式等场景，页面仍可用）。 */
export function saveUserTheme(settings: ThemeSettings, userId?: number): void {
  try {
    localStorage.setItem(storageKey(userId), JSON.stringify(settings))
  } catch {
    /* 忽略：见方法注释 */
  }
}

/**
 * 系统是不是暗色偏好（`prefers-color-scheme: dark`）。
 *
 * <p><b>跟随系统</b>模式用它。取不到（老浏览器）时按亮色算。</p>
 */
export function systemPrefersDark(): boolean {
  try {
    return window.matchMedia?.('(prefers-color-scheme: dark)').matches ?? false
  } catch {
    return false
  }
}

/**
 * 算最终的明暗（`auto` 要问系统）。
 *
 * @param mode 明暗模式
 */
export function resolveDark(mode: ThemeMode): boolean {
  if (mode === 'dark') {
    return true
  }
  if (mode === 'auto') {
    return systemPrefersDark()
  }
  return false
}

/**
 * 算 antd 的 {@code theme} 配置。
 *
 * @param settings 主题设置
 */
export function buildAntdTheme(settings: ThemeSettings): ThemeConfig {
  const dark = resolveDark(settings.mode)
  // 紧凑是**独立**的算法，可与明暗组合（antd 支持 algorithm 传数组）
  const algorithms = dark
    ? [antdTheme.darkAlgorithm, ...(settings.compact ? [antdTheme.compactAlgorithm] : [])]
    : settings.compact
      ? [antdTheme.compactAlgorithm]
      : [antdTheme.defaultAlgorithm]
  const token: ThemeConfig['token'] = {}
  if (settings.primary) {
    token.colorPrimary = settings.primary
  }
  if (settings.radius !== undefined && Number.isFinite(settings.radius)) {
    token.borderRadius = settings.radius
  }
  return { algorithm: algorithms, token }
}

/**
 * 监听系统明暗变化（`auto` 模式要跟着变）。
 *
 * @param onChange 变化回调
 * @returns 取消监听的函数
 */
export function watchSystemDark(onChange: () => void): () => void {
  try {
    const media = window.matchMedia?.('(prefers-color-scheme: dark)')
    if (!media) {
      return () => undefined
    }
    const listener = () => onChange()
    media.addEventListener?.('change', listener)
    return () => media.removeEventListener?.('change', listener)
  } catch {
    return () => undefined
  }
}

/** 预设主色（切换面板里的色板）。 */
export const PRIMARY_PRESETS = [
  { value: '', label: '默认蓝', color: '#1677ff' },
  { value: '#1677ff', label: '默认蓝', color: '#1677ff' },
  { value: '#722ed1', label: '酱紫', color: '#722ed1' },
  { value: '#13c2c2', label: '明青', color: '#13c2c2' },
  { value: '#52c41a', label: '常青', color: '#52c41a' },
  { value: '#fa8c16', label: '日橙', color: '#fa8c16' },
  { value: '#f5222d', label: '朱红', color: '#f5222d' },
  { value: '#eb2f96', label: '桃红', color: '#eb2f96' },
]
