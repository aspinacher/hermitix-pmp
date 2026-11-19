import { useSyncExternalStore } from 'react'

/**
 * Markdown 引擎的**全局选择**（模块级状态）——见 {@link MARKDOWN_ENGINES} 的全部可选项，
 * 默认是 `plain`（普通文本框）。
 *
 * <p>由宿主在启动时按「系统设置 › 编辑器」的 `editor.engine` 注入（{@link setMarkdownEngine}），
 * 已挂载的编辑器通过 {@link useMarkdownEngine} **即时重绘**（免刷新）。未知 / 缺省值回落到
 * {@link DEFAULT_ENGINE}——与宿主注入时的 `config['editor.engine'] ?? DEFAULT_ENGINE`
 * （`AppLayout` / `SystemConfig`）同一口径，避免「同一个空值、两条路给出两个引擎」。
 * 配置错了编辑器仍可用（不崩），但不会静默降到另一套交互。</p>
 */
export type MarkdownEngine = 'plain' | 'vditor' | 'milkdown' | 'bytemd'

/** 缺省引擎：库里没配 `editor.engine`、或配了不认识的值时用它。 */
export const DEFAULT_ENGINE: MarkdownEngine = 'plain'

/**
 * **引擎清单——唯一事实来源**：系统设置的下拉、合法性校验、默认值都读这里。
 *
 * <p>加一个引擎只需在这里补一行 + 在 {@link MarkdownEditor} 里补一个分支；
 * 别处（设置页的 options、normalize 的白名单）都是从这里派生的，不会再出现
 * 「加了引擎但设置页下拉里没有」这种两处不同步。</p>
 */
export const MARKDOWN_ENGINES: { value: MarkdownEngine; label: string; hint: string }[] = [
  { value: 'plain', label: '普通文本框', hint: '纯文本域、不做任何渲染——最轻最稳，默认项' },
  { value: 'vditor', label: 'Vditor（所见即所得）', hint: '即时渲染；支持贴图 / 拖拽文件上传' },
  { value: 'milkdown', label: 'Milkdown（Markdown 原生）', hint: 'ProseMirror 内核的所见即所得' },
  { value: 'bytemd', label: 'ByteMD（分栏）', hint: '左写右预览的经典分栏，兜底引擎' },
]

let current: MarkdownEngine = DEFAULT_ENGINE
const listeners = new Set<() => void>()

/** 设置全局引擎（宿主注入）；变更即通知已挂载编辑器重渲。 */
export function setMarkdownEngine(engine: string | null | undefined): void {
  const next = normalize(engine)
  if (next !== current) {
    current = next
    listeners.forEach((listener) => listener())
  }
}

/** 当前引擎（非 React 上下文用）。 */
export function getMarkdownEngine(): MarkdownEngine {
  return current
}

/** React 订阅当前引擎（`useSyncExternalStore`，免刷新切换）。 */
export function useMarkdownEngine(): MarkdownEngine {
  return useSyncExternalStore(subscribe, getMarkdownEngine, getMarkdownEngine)
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

function normalize(engine: string | null | undefined): MarkdownEngine {
  const value = (engine ?? '').trim().toLowerCase()
  // 白名单从清单派生：加了引擎忘了改这里，会让新引擎被静默降级成默认项
  return MARKDOWN_ENGINES.some((item) => item.value === value)
    ? (value as MarkdownEngine)
    : DEFAULT_ENGINE
}
