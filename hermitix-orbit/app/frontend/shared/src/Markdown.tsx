import { Suspense, lazy, useLayoutEffect, useRef, useState } from 'react'
import { Input } from 'antd'
import { Editor, Viewer } from '@bytemd/react'
import type { BytemdPlugin } from 'bytemd'
import gfm from '@bytemd/plugin-gfm'
import highlight from '@bytemd/plugin-highlight'
import 'bytemd/dist/index.css'
import 'highlight.js/styles/github.css'
import { useMarkdownEngine, type MarkdownEngine } from './markdown/engineStore'

/** Vditor / Milkdown 两引擎**按需加载**（进不了首包，只有切到它时才拉取）。 */
const VditorEditor = lazy(() => import('./markdown/VditorEditor'))
const MilkdownEditor = lazy(() => import('./markdown/MilkdownEditor'))

/**
 * **长文本的 Markdown 编辑 / 渲染**——平台里「长文本」字段统一走这道门面，一处实现、各处共用。
 *
 * <p>引擎由「系统设置 › 编辑器」的 `editor.engine` 决定（{@link MARKDOWN_ENGINES} 是全部选项）：
 * 默认 **普通文本框**（纯 textarea，不拉任何富文本依赖），另有 Vditor / Milkdown / ByteMD。
 * `plain` 与 `bytemd` 走首包，Vditor / Milkdown **按需懒加载**——不用它们就不付那笔体积。</p>
 *
 * <p>{@link MarkdownEditor} 是编辑器（写），{@link MarkdownView} 是只读渲染（看）。</p>
 *
 * <p><b>与 antd Form 配合</b>：各引擎的 `onChange` 都直接给**字符串**（不是事件对象），
 * 所以包在 {@code Form.Item} 里时要加 {@code getValueFromEvent={(v: string) => v}}——
 * 否则 antd 会按 `e.target.value` 取值取到 undefined。</p>
 */
const plugins = [gfm(), highlight()]

/** 编辑器 / 只读渲染共用的一套样式（容器圆角 + 预览排版），只挂一次。 */
const BASE_CSS = `
.hermitix-orbit-md { --hmd-border: #e5e7eb; }
.hermitix-orbit-md-editor { border: 1px solid var(--hmd-border); border-radius: 8px; overflow: hidden; transition: border-color .2s, box-shadow .2s; }
.hermitix-orbit-md-editor:focus-within { border-color: #4096ff; box-shadow: 0 0 0 2px rgba(5,145,255,.1); }
.hermitix-orbit-md-editor .bytemd { height: 100%; }
.hermitix-orbit-md-editor .bytemd-toolbar { background: #fafafa; border-bottom: 1px solid var(--hmd-border); }
.hermitix-orbit-md-view a { color: #1677ff; }
.hermitix-orbit-md-view .markdown-body { font-size: 14px; line-height: 1.7; }
.hermitix-orbit-md-view .markdown-body table th,
.hermitix-orbit-md-view .markdown-body table td { padding: 4px 10px; }
.hermitix-orbit-md-view .markdown-body pre { border-radius: 6px; }
.hermitix-orbit-md-view .markdown-body code:not(pre code) { background: rgba(175,184,193,.16); border-radius: 4px; padding: 1px 5px; }
`

const COMPACT_CSS = `
.hermitix-orbit-md-compact .markdown-body { font-size: 13px; background: transparent; line-height: 1.6; }
.hermitix-orbit-md-compact .markdown-body p { margin: 0 0 4px; }
.hermitix-orbit-md-compact .markdown-body h1,
.hermitix-orbit-md-compact .markdown-body h2,
.hermitix-orbit-md-compact .markdown-body h3,
.hermitix-orbit-md-compact .markdown-body h4 { font-size: 14px; margin: 6px 0 4px; padding-bottom: 0; border-bottom: none; }
.hermitix-orbit-md-compact .markdown-body ul,
.hermitix-orbit-md-compact .markdown-body ol { margin: 0 0 4px; padding-left: 18px; }
.hermitix-orbit-md-compact .markdown-body pre { margin: 0 0 4px; padding: 6px 8px; font-size: 12px; }
.hermitix-orbit-md-compact .markdown-body code { font-size: 12px; }
.hermitix-orbit-md-compact .markdown-body blockquote { margin: 0 0 4px; padding: 0 8px; }
.hermitix-orbit-md-compact .markdown-body table { font-size: 12px; }
.hermitix-orbit-md-compact .markdown-body table th,
.hermitix-orbit-md-compact .markdown-body table td { padding: 2px 6px; }
.hermitix-orbit-md-compact .markdown-body img { max-width: 100%; }
.hermitix-orbit-md-compact .markdown-body > :last-child { margin-bottom: 0; }
`

/**
 * Markdown 编辑器（写）的**统一门面**——按全局引擎（「系统设置 › 编辑器」的 `editor.engine`）选
 * `vditor` / `milkdown` / `bytemd`。
 *
 * <p>props 与既有兼容（`value` / `onChange` / `height` / `minHeight`），新增可选 `engine` 覆盖全局。
 * 引擎切换**即时生效**（`useMarkdownEngine` 订阅重渲）；`vditor` 按需动态加载（不进首包）。</p>
 *
 * <p><b>高度档</b>（S-82：实测含 4 个编辑器的弹窗总高 2338px、确定按钮落在首屏外）：
 * <ul>
 *   <li>**整页默认** `height='58vh'`（长文本仍要给足写作区），但 `minHeight` 降到 160——
 *       视口矮时编辑器跟着缩，不再把弹窗顶出屏幕；</li>
 *   <li>**`compact` 档**：`height='22vh'`——一个弹窗里放 3~4 个编辑器也都在首屏内，
 *       要写长文可拖编辑器右下角放大（`resize: vertical`）；</li>
 *   <li>**弹窗内自动 compact**：门面探测自身是否在 antd Modal 内（`.ant-modal`）——
 *       是则不必调用方传参就自动用紧凑档。为什么自动：含长文本的弹窗遍布各插件
 *       （用例 / 计划 / 脚本 / 安全 / 前端 / 角色 / 项目 / 会议…），逐个调用点传参
 *       漏一处就再犯「弹窗高出屏幕」；显式传 `height` / `compact` 仍可覆盖。</li>
 * </ul></p>
 */
export interface MarkdownEditorProps {
  value?: string
  onChange?: (value: string) => void
  /** 编辑区高度（默认 58vh；compact 档 22vh） */
  height?: number | string
  /** 最小高度（默认 160；compact 档 120） */
  minHeight?: number
  /** 覆盖全局引擎（一般不用；全局由系统设置控制） */
  engine?: MarkdownEngine
  placeholder?: string
  /** **额外 ByteMD 插件**（逃生口；仅 `bytemd` 引擎生效）——如 docs 的「右键插入」菜单 */
  extras?: BytemdPlugin[]
  /** 紧凑档：弹窗 / 表单里多个编辑器时用（编辑区矮、随视口缩，不再把弹窗顶出屏幕） */
  compact?: boolean
}

export function MarkdownEditor({
  value,
  onChange,
  height,
  minHeight,
  engine,
  placeholder,
  extras,
  compact,
}: MarkdownEditorProps) {
  const globalEngine = useMarkdownEngine()
  const active = engine ?? globalEngine
  // 弹窗内自动紧凑档（S-82 二轮）：挂载时探测自身是否在 Modal / Drawer 里。
  // useLayoutEffect 里 setState 会在浏览器绘制前同步重渲——探测不会引起闪动。
  const hostRef = useRef<HTMLDivElement | null>(null)
  const [inOverlay, setInOverlay] = useState(false)
  useLayoutEffect(() => {
    const host = hostRef.current
    if (host) {
      setInOverlay(Boolean(host.closest('.ant-modal, .ant-drawer')))
    }
  }, [])
  const compactTier = compact ?? (inOverlay && height === undefined)
  const resolvedHeight = height ?? (compactTier ? '22vh' : '58vh')
  const resolvedMinHeight = minHeight ?? (compactTier ? 120 : 160)

  // 普通文本框（**默认引擎**）：纯 textarea，不渲染、不懒加载任何富文本依赖。
  // 语雀/Notion 那类富编辑器对「只记几行字」的字段是负担——首包更大、生命周期更脆
  // （Vditor 的异步初始化与 React 卸载有过竞态），所以默认给最朴素的一个。
  if (active === 'plain') {
    return (
      <div ref={hostRef}>
        <Input.TextArea
          value={value ?? ''}
          onChange={(event) => onChange?.(event.target.value)}
          placeholder={placeholder}
          style={{ height: resolvedHeight, minHeight: resolvedMinHeight, resize: 'vertical', fontSize: 13, lineHeight: 1.7 }}
        />
      </div>
    )
  }

  if (active === 'vditor') {
    return (
      <div ref={hostRef} className="hermitix-orbit-md" style={{ height: resolvedHeight, minHeight: resolvedMinHeight }}>
        <style>{BASE_CSS}</style>
        <Suspense fallback={<div className="hermitix-orbit-md-editor" style={{ height: '100%' }} />}>
          <VditorEditor value={value} onChange={onChange} placeholder={placeholder} />
        </Suspense>
      </div>
    )
  }

  if (active === 'milkdown') {
    return (
      <div ref={hostRef} className="hermitix-orbit-md" style={{ height: resolvedHeight, minHeight: resolvedMinHeight }}>
        <style>{BASE_CSS}</style>
        <Suspense fallback={<div className="hermitix-orbit-md-editor" style={{ height: '100%' }} />}>
          <MilkdownEditor value={value} onChange={onChange} />
        </Suspense>
      </div>
    )
  }

  // bytemd（其余 / 兜底）
  return (
    <div ref={hostRef} className="hermitix-orbit-md" style={{ height: resolvedHeight, minHeight: resolvedMinHeight }}>
      <style>{BASE_CSS}</style>
      <div className="hermitix-orbit-md-editor" style={{ height: '100%' }}>
        <Editor value={value ?? ''} plugins={extras && extras.length ? [...plugins, ...extras] : plugins}
          onChange={(next) => onChange?.(next ?? '')} />
      </div>
    </div>
  )
}

/**
 * Markdown 只读渲染（看）。`compact` 收掉默认外边距，适合便签 / 卡片内的紧凑排版。
 */
/** 只读渲染入参（barrel 的懒加载包装要用同一份类型，故导出——不各写一份）。 */
export interface MarkdownViewProps {
  value?: string
  compact?: boolean
}

export function MarkdownView({ value, compact }: MarkdownViewProps) {
  return (
    <div className={compact ? 'hermitix-orbit-md hermitix-orbit-md-view hermitix-orbit-md-compact' : 'hermitix-orbit-md hermitix-orbit-md-view'}
      style={{ wordBreak: 'break-word' }}>
      <style>{BASE_CSS}{COMPACT_CSS}</style>
      <Viewer value={value ?? ''} plugins={plugins} />
    </div>
  )
}
