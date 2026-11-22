import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import type { Locale } from 'antd/es/locale'
import zhCN from 'antd/locale/zh_CN'
import zhTW from 'antd/locale/zh_TW'
import enUS from 'antd/locale/en_US'
import dayjs from 'dayjs'
import 'dayjs/locale/zh-cn'
import 'dayjs/locale/zh-tw'
import 'dayjs/locale/en'
import { http } from '../api/http'
import { useAuth } from '../auth/AuthContext'

/**
 * **界面语言上下文**（S-87 P1）：语言切换真的能用。
 *
 * <p><b>此前的问题</b>：sys_config 有 {@code locale.language} 键但**前端没有任何地方读它**，
 * antd locale 在 ThemeProvider 里硬编码 {@code zhCN}——管理员改配置毫无作用。</p>
 *
 * <p><b>生效顺序（与主题同口径）</b>：**用户覆盖 > 平台默认 > 内置缺省（zh-CN）**。
 * 用户覆盖存 {@code localStorage}（按用户 id 隔离 ⇒ 换用户各选各的），
 * 平台默认读 {@code sys_config}（管理员在「基础配置 › 界面」里改）。</p>
 *
 * <p><b>P1 范围口径</b>：本 Provider 让 antd 组件区（日期 / 分页 / 弹窗按钮 / 空态等）
 * 真正跟随语言；业务文案目录（菜单 / 页面标题翻译）是 P2（文案键与 S-129 一处定义）。</p>
 */
export type AppLanguage = 'zh-CN' | 'zh-TW' | 'en-US'

/** 支持的语言清单（顺序即选择器展示顺序）。 */
export const SUPPORTED_LANGUAGES: { code: AppLanguage; label: string }[] = [
  { code: 'zh-CN', label: '简体中文' },
  { code: 'zh-TW', label: '繁體中文' },
  { code: 'en-US', label: 'English' },
]

/** 语言 → antd locale 对象。 */
const ANTD_LOCALES: Record<AppLanguage, Locale> = {
  'zh-CN': zhCN,
  'zh-TW': zhTW,
  'en-US': enUS,
}

/** 语言 → dayjs locale 名。 */
const DAYJS_LOCALES: Record<AppLanguage, string> = {
  'zh-CN': 'zh-cn',
  'zh-TW': 'zh-tw',
  'en-US': 'en',
}

/** 存储键（与 hermitix-orbit.theme 同族，按用户 id 隔离在 load/save 里处理）。 */
const STORAGE_KEY = 'hermitix-orbit.locale'

function isSupported(value: unknown): value is AppLanguage {
  return typeof value === 'string' && SUPPORTED_LANGUAGES.some((l) => l.code === value)
}

function storageKey(userId: string | number | undefined): string {
  return userId === undefined ? STORAGE_KEY : `${STORAGE_KEY}.${userId}`
}

function loadUserLanguage(userId: string | number | undefined): AppLanguage | null {
  try {
    const raw = localStorage.getItem(storageKey(userId))
    return isSupported(raw) ? (raw as AppLanguage) : null
  } catch {
    return null
  }
}

function saveUserLanguage(lang: AppLanguage, userId: string | number | undefined): void {
  try {
    localStorage.setItem(storageKey(userId), lang)
  } catch {
    /* 本地存储不可用时静默——刷新后回落平台默认 */
  }
}

/** 平台配置值 → 支持的语言（非法值回 zh-CN）。 */
function languageFromConfig(config: Record<string, string> | undefined): AppLanguage {
  const raw = config?.['locale.language']
  return isSupported(raw) ? (raw as AppLanguage) : 'zh-CN'
}

interface LocaleContextValue {
  /** 当前生效语言 */
  language: AppLanguage
  /** 当前语言对应的 antd locale（喂 ConfigProvider） */
  antdLocale: Locale
  /** 切语言（立即生效并持久化到用户覆盖） */
  update(lang: AppLanguage): void
  /** 恢复平台默认（清掉用户覆盖） */
  reset(): void
}

const LocaleContext = createContext<LocaleContextValue | null>(null)

export function LocaleProvider({ children }: { children: ReactNode }) {
  const { user } = useAuth()
  const userId = user?.userId
  /** 平台默认（sys_config locale.language）。 */
  const [platformLanguage, setPlatformLanguage] = useState<AppLanguage>('zh-CN')
  /** 用户覆盖。 */
  const [userLanguage, setUserLanguage] = useState<AppLanguage | null>(null)

  // 平台默认：登录后拉一次配置
  useEffect(() => {
    if (!user) {
      setPlatformLanguage('zh-CN')
      return
    }
    http
      .get<Record<string, string>>('/api/v1/system/config')
      .then((config) => setPlatformLanguage(languageFromConfig(config)))
      .catch(() => setPlatformLanguage('zh-CN'))
  }, [user])

  // 用户覆盖：按用户 id 取（换用户 ⇒ 换偏好）
  useEffect(() => {
    setUserLanguage(loadUserLanguage(userId))
  }, [userId])

  const language = userLanguage ?? platformLanguage

  // dayjs 全局 locale：日期格式化（DatePicker / 相对时间）跟着变
  useEffect(() => {
    dayjs.locale(DAYJS_LOCALES[language])
  }, [language])

  const update = useCallback((lang: AppLanguage) => {
    setUserLanguage(lang)
    saveUserLanguage(lang, userId)
  }, [userId])

  const reset = useCallback(() => {
    setUserLanguage(null)
    // 清掉覆盖后回落平台默认——这里需要平台值，由 effect 重算即可；先落当前平台值
    saveUserLanguage(platformLanguage, userId)
    setUserLanguage(null)
  }, [platformLanguage, userId])

  const antdLocale = ANTD_LOCALES[language]

  const value = useMemo<LocaleContextValue>(
    () => ({ language, antdLocale, update, reset }),
    [language, antdLocale, update, reset],
  )

  return <LocaleContext.Provider value={value}>{children}</LocaleContext.Provider>
}

/** 取语言上下文（必须在 LocaleProvider 内使用）。 */
export function useLocale(): LocaleContextValue {
  const value = useContext(LocaleContext)
  if (!value) {
    throw new Error('useLocale 必须在 LocaleProvider 内使用')
  }
  return value
}
