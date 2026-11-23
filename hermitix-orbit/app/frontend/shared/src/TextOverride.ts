import { useSyncExternalStore } from 'react'

/**
 * **提示文本覆盖层**（S-129，22 册）：键留代码、覆盖值进数据——管理员在「提示文本」配置页
 * 逐键覆盖界面提示语，值存后端 `sys_text_override`（键×语言一行），前端经 bundle 接口
 * 拉全量覆盖包（登录后一次 + 路由切换惰性 revalidate）。
 *
 * <p><b>合成顺序（22 册 §六，`resolveText` 单测钉死）</b>：
 * `管理员覆盖(locale) → 管理员覆盖('*') → 内置翻译(locale) → 内置翻译(zh-CN 基准) → 不渲染`——
 * 与 i18next 官方回退链同构，管理员覆盖插在同具体度内置值之上。</p>
 *
 * <p><b>为什么是模块级 store 而不是 Context</b>：`ConceptHint` 住在契约包、被宿主与插件页面
 * 共用（几十处调用点），经 props/Context 穿透不现实——与 `,/markdown/engineStore` 同款：
 * 宿主的 Provider 注入（bundle / 当前语言），组件经 `useTextOverrideState` 订阅即时重绘。</p>
 */

/** 覆盖包形状（GET /api/v1/system/hint-texts/bundle 的 data）。 */
export interface TextOverrideBundle {
  /** 版本指纹（count@max(updated_at)）：If-None-Match revalidate 用，变更才应用。 */
  version: string
  /** 覆盖值：键 → 语言 → 文案。 */
  overrides: Record<string, Record<string, string>>
}

/** 内置目录的**基准语言**（S-87：zh-CN.json 是唯一允许"全"的文件）。 */
export const BUILTIN_BASE_LOCALE = 'zh-CN'

/** 全语言兜底键（预留，22 册 §四 locale 列注释）：覆盖它 = 所有语言都生效。 */
export const ALL_LOCALES = '*'

/** 内置文案目录形状（键 → 基准语言文案；CONCEPTS 同形）。 */
export type TextBuiltins = Record<string, string>

let overrides: Record<string, Record<string, string>> = {}
let version = ''
/** 当前生效语言（宿主 Provider 按界面语言注入；P1 内置目录仅 zh-CN 基准，合成顺序里回落）。 */
let locale = BUILTIN_BASE_LOCALE
const listeners = new Set<() => void>()

/**
 * 快照缓存（S-320 修复）：`useSyncExternalStore` 用 `Object.is` 比对 getSnapshot 的返回——
 * 每次调用都造新对象会触发 React #185「Maximum update depth exceeded」无限重绘
 * （凡渲染 ConceptHint 的页面整页进错误边界，e2e 首跑揭出）。故只在 emit 时作废重建。
 */
let cachedSnapshot: TextOverrideState | null = null

function emit(): void {
  cachedSnapshot = null
  listeners.forEach((listener) => listener())
}
  listeners.forEach((listener) => listener())
}

/** 挂接覆盖包（宿主登录后 / revalidate 拉到新包时；version 未变的包不重复触发重绘）。 */
export function applyTextBundle(bundle: TextOverrideBundle | null | undefined): void {
  const nextVersion = bundle?.version ?? ''
  if (nextVersion === version) {
    return
  }
  overrides = bundle?.overrides ?? {}
  version = nextVersion
  emit()
}

/** 注入当前界面语言（宿主 Provider 随 LocaleContext 变化调；换语言即重绘）。 */
export function setTextLocale(next: string | null | undefined): void {
  const value = next && next.trim() !== '' ? next : BUILTIN_BASE_LOCALE
  if (value !== locale) {
    locale = value
    emit()
  }
}

/** 会话内直更（管理员在配置页保存后立即调用——正在看的页面即时换文案，22 册 §三）。 */
export function setTextOverride(key: string, overrideLocale: string, value: string): void {
  const perKey = { ...(overrides[key] ?? {}) }
  perKey[overrideLocale] = value
  overrides = { ...overrides, [key]: perKey }
  emit()
}

/** 恢复默认（管理员删除某语言的覆盖行后调用；该语言是最后一行时整键摘除）。 */
export function removeTextOverride(key: string, overrideLocale: string): void {
  const perKey = overrides[key]
  if (!perKey || !(overrideLocale in perKey)) {
    return
  }
  const rest = { ...perKey }
  delete rest[overrideLocale]
  if (Object.keys(rest).length === 0) {
    const { [key]: _removed, ...others } = overrides
    overrides = others
  } else {
    overrides = { ...overrides, [key]: rest }
  }
  emit()
}

/** 会话登出时清空覆盖（回落内置文案）。 */
export function resetTextOverrides(): void {
  if (version === '' && Object.keys(overrides).length === 0) {
    return
  }
  overrides = {}
  version = ''
  emit()
}

/** 当前覆盖状态快照（订阅粒度 = 整包；覆盖包很小，整包快照最简单也最不容易漏更新）。 */
export interface TextOverrideState {
  /** 当前生效语言 */
  locale: string
  /** 覆盖值（键 → 语言 → 文案） */
  overrides: Record<string, Record<string, string>>
  /** 覆盖包版本指纹 */
  version: string
}

function snapshot(): TextOverrideState {
  if (cachedSnapshot === null) {
    cachedSnapshot = { locale, overrides, version }
  }
  return cachedSnapshot
}
  return { locale, overrides, version }
}

/** 当前生效语言（非 React 上下文用；组件内请用 useTextOverrideState 订阅）。 */
export function currentTextLocale(): string {
  return locale
}

/** 当前覆盖值快照（非 React 上下文用）。 */
export function currentTextOverrides(): Record<string, Record<string, string>> {
  return overrides
}

/** React 订阅覆盖层（ConceptHint 等合成消费点用它即时重绘）。 */export function useTextOverrideState(): TextOverrideState {
  return useSyncExternalStore(subscribe, snapshot, snapshot)
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

/**
 * **合成纯函数**（22 册 §六）：按覆盖层与内置目录解析一条文案。
 *
 * <pre>
 * 覆盖(locale) → 覆盖('*') → 内置(locale) → 内置(zh-CN 基准) → undefined（调用方不渲染）
 * </pre>
 *
 * <p>空串覆盖 = 未覆盖（后端禁存空串，防御性兜底）；`builtins` 是**基准语言**目录
 * （CONCEPTS / S-87-P2 后的 zh-CN.json），故 `builtin` 段对任意 locale 都先查基准、再兜底 zh-CN。</p>
 *
 * @param key        文案键（`域.对象.用途`；概念提示 = 路由 key）
 * @param locale     当前生效语言（如 zh-CN / zh-TW / en-US）
 * @param builtins   内置目录（基准语言）
 * @param overrides  覆盖值（键 → 语言 → 文案）
 * @returns 文案；取不到时 undefined（**不渲染**，不留空壳）
 */
export function resolveText(
  key: string,
  locale: string,
  builtins: TextBuiltins,
  overrides: Record<string, Record<string, string>>,
): string | undefined {
  const fromOverride = (locale0: string): string | undefined => {
    const value = overrides[key]?.[locale0]
    return typeof value === 'string' && value !== '' ? value : undefined
  }
  if (locale !== ALL_LOCALES && fromOverride(locale) !== undefined) {
    return fromOverride(locale)
  }
  const universal = fromOverride(ALL_LOCALES)
  if (universal !== undefined) {
    return universal
  }
  const builtin = (locale0: string): string | undefined => {
    const value = builtins[key]
    return typeof value === 'string' && value !== '' ? value : undefined
  }
  if (locale !== BUILTIN_BASE_LOCALE && builtin(locale) !== undefined) {
    return builtin(locale)
  }
  return builtin(BUILTIN_BASE_LOCALE)
}
