import { useEffect, useMemo, useRef, useState } from 'react'
import { Menu } from 'antd'
import type { MenuProps } from 'antd'
import type { BytemdEditorContext, BytemdPlugin } from 'bytemd'
import { MarkdownEditor as SharedMarkdownEditor, MarkdownView } from '@hermitix-orbit/plugin-ui'
import type { DocEditorProps } from '../docTypes'

/**
 * Markdown 编辑器（ByteMD，字节跳动的开源编辑器）：默认**左右分栏**——左边写、右边实时预览。
 * 只读（分享页）用 `Viewer` 渲染成品。GFM 插件带来表格 / 任务列表 / 删除线等扩展语法。
 *
 * <p><b>右键菜单（需求 9，「类 Word」编辑）</b>：编辑区右键弹出常用 Markdown 片段菜单
 * （加粗 / 斜体 / 行内代码 / 链接 / 标题 / 列表 / 引用 / 代码块 / 表格 / 分割线），点一下即
 * 在**光标处插入**——不必记语法。落法见下面的 `contextMenuPlugin`：ByteMD 把 CodeMirror 实例
 * 通过 {@link BytemdEditorContext} 交出来，我们直接在它的 DOM 上挂 `contextmenu`。</p>
 *
 * <p>未启用代码高亮插件（会拉进整个 highlight.js，chunk 很大）；需要时再按需加。</p>
 */
/** CodeMirror 5 实例（ByteMD 基于 CM5，类型来自 @types/codemirror） */
type CM = BytemdEditorContext['editor']

/** 把 `text` 插到光标处（有选区则替换），并把光标 / 选区落到 `selStart..selEnd`（相对插入起点）。 */
function insertSnippet(cm: CM, text: string, selStart?: number, selEnd?: number) {
  const doc = cm.getDoc()
  const from = doc.getCursor('from')
  const to = doc.getCursor('to')
  const base = doc.indexFromPos(from)
  doc.replaceRange(text, from, to)
  if (selStart != null) {
    doc.setSelection(doc.posFromIndex(base + selStart), doc.posFromIndex(base + (selEnd ?? selStart)))
  } else {
    doc.setCursor(doc.posFromIndex(base + text.length))
  }
  cm.focus()
}

/** 用 `marker` 包住选区；无选区则插入占位并选中之（接着打字即覆盖）。 */
function wrapSelection(cm: CM, before: string, after: string, placeholder: string) {
  const doc = cm.getDoc()
  const selected = doc.getSelection()
  if (selected) {
    insertSnippet(cm, `${before}${selected}${after}`, before.length, before.length + selected.length)
  } else {
    insertSnippet(cm, `${before}${placeholder}${after}`, before.length, before.length + placeholder.length)
  }
}

/** 给选区覆盖的每一行加前缀（列表 / 引用 / 标题）；前缀可按行号生成（有序列表用）。 */
function prefixLines(cm: CM, prefix: string | ((index: number) => string)) {
  const doc = cm.getDoc()
  cm.operation(() => {
    for (const range of doc.listSelections()) {
      const fromLine = Math.min(range.anchor.line, range.head.line)
      const toLine = Math.max(range.anchor.line, range.head.line)
      for (let line = fromLine; line <= toLine; line++) {
        doc.replaceRange(typeof prefix === 'function' ? prefix(line - fromLine) : prefix, { line, ch: 0 })
      }
    }
  })
  cm.focus()
}

/** 右键菜单的片段：key → 文案 + 插入动作。 */
const SNIPPETS: { key: string; label: string; run: (cm: CM) => void }[] = [
  { key: 'bold', label: '加粗', run: (cm) => wrapSelection(cm, '**', '**', '加粗文字') },
  { key: 'italic', label: '斜体', run: (cm) => wrapSelection(cm, '*', '*', '斜体文字') },
  { key: 'inlineCode', label: '行内代码', run: (cm) => wrapSelection(cm, '`', '`', '代码') },
  {
    key: 'link', label: '链接',
    run: (cm) => {
      const selected = cm.getDoc().getSelection() || '链接文字'
      insertSnippet(cm, `[${selected}](url)`, 1, 1 + selected.length)
    },
  },
  { key: 'h2', label: '二级标题', run: (cm) => prefixLines(cm, '## ') },
  { key: 'ul', label: '无序列表', run: (cm) => prefixLines(cm, '- ') },
  { key: 'ol', label: '有序列表', run: (cm) => prefixLines(cm, (index) => `${index + 1}. `) },
  { key: 'quote', label: '引用', run: (cm) => prefixLines(cm, '> ') },
  { key: 'codeBlock', label: '代码块', run: (cm) => insertSnippet(cm, '```\n\n```', 4, 4) },
  {
    key: 'table', label: '表格',
    run: (cm) => insertSnippet(cm, '| 列 1 | 列 2 |\n| --- | --- |\n|  |  |'),
  },
  { key: 'hr', label: '分割线', run: (cm) => insertSnippet(cm, '\n---\n') },
]

/** 菜单项（antd）：粗体一组、块级一组。 */
const menuItems: MenuProps['items'] = [
  { key: 'bold', label: '加粗' },
  { key: 'italic', label: '斜体' },
  { key: 'inlineCode', label: '行内代码' },
  { key: 'link', label: '链接' },
  { type: 'divider' },
  { key: 'h2', label: '二级标题' },
  { key: 'ul', label: '无序列表' },
  { key: 'ol', label: '有序列表' },
  { key: 'quote', label: '引用' },
  { type: 'divider' },
  { key: 'codeBlock', label: '代码块' },
  { key: 'table', label: '表格' },
  { key: 'hr', label: '分割线' },
]

export default function MarkdownEditor({ value, onChange, readOnly }: DocEditorProps) {
  /** 编辑器上下文（CodeMirror 实例）——由下面的插件在挂载时交出 */
  const ctxRef = useRef<BytemdEditorContext | null>(null)
  const [menuAt, setMenuAt] = useState<{ x: number; y: number } | null>(null)

  /**
   * ByteMD 插件：抓取 CodeMirror 实例，并在其 DOM 上挂右键监听——
   * 右键不再弹浏览器菜单，而是在光标处弹自定义片段菜单。
   */
  const contextMenuPlugin: BytemdPlugin = useMemo(() => ({
    name: 'hermitix-orbit-context-menu',
    editorEffect(ctx: BytemdEditorContext) {
      ctxRef.current = ctx
      const dom = ctx.editor.getWrapperElement()
      const onContextMenu = (event: MouseEvent) => {
        event.preventDefault()
        // 把光标移到右键落点，插入即以该处为锚
        ctx.editor.setCursor(ctx.editor.coordsChar({ left: event.clientX, top: event.clientY }))
        setMenuAt({ x: event.clientX, y: event.clientY })
      }
      dom.addEventListener('contextmenu', onContextMenu)
      return () => {
        ctxRef.current = null
        dom.removeEventListener('contextmenu', onContextMenu)
      }
    },
  }), [])

  // 菜单开着时 Esc 关掉
  useEffect(() => {
    if (!menuAt) {
      return
    }
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setMenuAt(null)
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [menuAt])

  if (readOnly) {
    return <MarkdownView value={value} />
  }

  function runSnippet(key: string) {
    const ctx = ctxRef.current
    setMenuAt(null)
    if (!ctx) {
      return
    }
    SNIPPETS.find((snippet) => snippet.key === key)?.run(ctx.editor)
  }

  return (
    <div style={{ position: 'relative' }}>
      {/* 渲染交给共享门面；docs 的「右键插入」作为 extras 插件注入（仅 bytemd 引擎生效） */}
      <SharedMarkdownEditor value={value} onChange={onChange} engine="bytemd" extras={[contextMenuPlugin]} />
      {menuAt && (
        <>
          {/* 点空白处 / 再次右键关掉菜单 */}
          <div
            style={{ position: 'fixed', inset: 0, zIndex: 1040 }}
            onClick={() => setMenuAt(null)}
            onContextMenu={(event) => { event.preventDefault(); setMenuAt(null) }}
          />
          <Menu
            items={menuItems}
            style={{ position: 'fixed', left: menuAt.x, top: menuAt.y, zIndex: 1050 }}
            onClick={({ key }) => runSnippet(key)}
          />
        </>
      )}
    </div>
  )
}
