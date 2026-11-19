import { useEffect, useRef, useState } from 'react'
import * as monaco from 'monaco-editor'
import { Dropdown } from 'antd'
import type { MenuProps } from 'antd'
import editorWorker from 'monaco-editor/esm/vs/editor/editor.worker?worker'
import tsWorker from 'monaco-editor/esm/vs/language/typescript/ts.worker?worker'

/**
 * 代码编辑器（S-93c）：**Monaco**（VS Code 的编辑器本体，用户 2026-10-26 批准引入）——
 * 换来最接近 VS Code 的体验（缩略图 / 括号匹配 / 多光标 / 查找替换 / 快捷键）。
 *
 * <p>**worker 本地打包**（`?worker` 由 Vite 打成独立 chunk，从本站加载）——**零外链**
 * （Monaco 默认会去 CDN 拉 loader，内网必挂；与 Vditor 自托管同一教训）。</p>
 *
 * <p>多文件：按 `path` 建 **model**（同一个编辑器 `setModel` 切换）——每个文件各自保留
 * 撤销栈与光标位置，切换标签不丢历史（这是「像 IDE」的关键一条）。</p>
 */
;(self as unknown as { MonacoEnvironment: { getWorker(id: string, label: string): Worker } }).MonacoEnvironment = {
  // JS / TS 语言走 **TS worker**（否则「provideInlayHints / getNavigationTree 缺失」报错）；其余走基础 editor worker
  getWorker: (_id, label) =>
    label === 'typescript' || label === 'javascript' ? new tsWorker() : new editorWorker(),
}

/** 文件 → model（模块级缓存：切换标签复用同一 model，撤销栈得以保留）。 */
const models = new Map<string, monaco.editor.ITextModel>()

function modelFor(path: string, language: string, value: string): monaco.editor.ITextModel {
  let model = models.get(path)
  if (!model) {
    model = monaco.editor.createModel(value, language)
    models.set(path, model)
  }
  return model
}

/** 编辑器入参（barrel 的懒加载包装要用同一份类型，故导出——不各写一份）。 */
export interface CodeEditorProps {
  value?: string
  onChange?: (next: string) => void
  /** 高度：数字（px）或 CSS 长度串（如 `'100%'`——IDE 场景要填满父容器时用）。默认 240 */
  height?: number | string
  /** IDE 场景的深色主题（vs-dark）；默认浅色（表单里用） */
  dark?: boolean
  readOnly?: boolean
  /** Monaco 语言 id：脚本用 java（同 JVM 系，groovy 着色够用）、声明用 yaml */
  language?: string
  /** 多文件标识（IDE 里传虚拟文件路径；同一 path = 同一 model） */
  path?: string
}

export default function CodeEditor({
  value = '', onChange, height = 240, dark = false, readOnly = false,
  language = 'java', path = 'default',
}: CodeEditorProps) {
  const hostRef = useRef<HTMLDivElement | null>(null)
  const editorRef = useRef<monaco.editor.IStandaloneCodeEditor | null>(null)
  // S-282：自绘**中文右键菜单**——monaco ESM 无 NLS 本地化包（内置菜单全英文，用户判「看着很奇怪」），
  // 与全站 antd 一套皮（S-236 的同款理由）。菜单项直接 trigger 编辑器内置 action。
  const [ctxMenu, setCtxMenu] = useState<{ x: number; y: number } | null>(null)
  // 点编辑器外任意处关菜单（菜单项自身 onClick 也会关）
  useEffect(() => {
    if (!ctxMenu) return
    const close = () => setCtxMenu(null)
    document.addEventListener('mousedown', close)
    return () => document.removeEventListener('mousedown', close)
  }, [ctxMenu])
  const changeRef = useRef(onChange)
  changeRef.current = onChange

  // 建编辑器（只一次）；高度够大才开缩略图——表单里的小编辑器不需要
  useEffect(() => {
    if (!hostRef.current) return
    const editor = monaco.editor.create(hostRef.current, {
      model: modelFor(path, language, value),
      theme: dark ? 'vs-dark' : 'vs',
      readOnly,
      // 高度够大才开缩略图——表单里的小编辑器不需要；字符串高度（如 '100%'，IDE 填满场景）按「够大」算
      minimap: { enabled: typeof height === 'string' || height >= 400 },
      fontSize: 13,
      scrollBeyondLastLine: false,
      automaticLayout: true,
      tabSize: 2,
      renderWhitespace: 'selection',
    })
    editorRef.current = editor
    const subscription = editor.onDidChangeModelContent(() => changeRef.current?.(editor.getValue()))
    return () => {
      subscription.dispose()
      editor.dispose()
      editorRef.current = null
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  // 切文件：换 model（各自保留撤销栈 / 光标）
  useEffect(() => {
    const editor = editorRef.current
    if (!editor) return
    const model = modelFor(path, language, value)
    if (editor.getModel() !== model) editor.setModel(model)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [path, language])

  // 外部值变化（重新加载 / 上级重置）→ 同步进 model；编辑器自身变更由等值判断挡住，不回流
  useEffect(() => {
    const model = editorRef.current?.getModel()
    if (model && model.getValue() !== value) {
      model.setValue(value)
    }
  }, [value, path])

  useEffect(() => {
    editorRef.current?.updateOptions({ readOnly, theme: dark ? 'vs-dark' : 'vs' })
  }, [readOnly, dark])

  const runAction = (id: string) => {
    editorRef.current?.getAction(id)?.run()
    setCtxMenu(null)
  }
  const items: MenuProps['items'] = [
    { key: 'undo', label: '撤销', disabled: readOnly, onClick: () => editorRef.current?.trigger('editor', 'undo', null) },
    { key: 'redo', label: '重做', disabled: readOnly, onClick: () => editorRef.current?.trigger('editor', 'redo', null) },
    { type: 'divider' },
    { key: 'cut', label: '剪切', disabled: readOnly, onClick: () => runAction('editor.action.clipboardCutAction') },
    { key: 'copy', label: '复制', onClick: () => runAction('editor.action.clipboardCopyAction') },
    { key: 'paste', label: '粘贴', disabled: readOnly, onClick: () => runAction('editor.action.clipboardPasteAction') },
    { type: 'divider' },
    { key: 'selectAll', label: '全选', onClick: () => editorRef.current?.trigger('editor', 'selectAll', null) },
  ]
  return (
    <div
      ref={hostRef}
      onContextMenu={(event) => {
        event.preventDefault()
        setCtxMenu({ x: event.clientX, y: event.clientY })
      }}
      style={{ height, border: dark ? 'none' : '1px solid #d9d9d9', borderRadius: dark ? 0 : 6, overflow: 'hidden', position: 'relative' }}
    >
      {ctxMenu && (
        <div style={{ position: 'fixed', left: ctxMenu.x, top: ctxMenu.y, zIndex: 1100 }}>
          <Dropdown
            menu={{ items, onClick: () => setCtxMenu(null) }}
            open
            trigger={[]}
          >
            <div style={{ width: 1, height: 1 }} />
          </Dropdown>
        </div>
      )}

    </div>
  )
}
