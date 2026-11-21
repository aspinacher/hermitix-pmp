import { useCallback, useEffect, useId, useRef, useState } from 'react'
import type { KeyboardEvent as ReactKeyboardEvent } from 'react'
import { Button, Space, Tooltip, message } from 'antd'
import {
  DownloadOutlined, FileImageOutlined, RedoOutlined, UndoOutlined,
} from '@ant-design/icons'
import type { DocEditorProps } from '../docTypes'
import { showError } from '@hermitix-orbit/plugin-ui'

/** 把渲染出的 SVG 转成 PNG 的 Blob（白底、按 scale 放大，导出更清晰）。 */
async function svgToPng(svg: string, scale = 2): Promise<Blob | null> {
  const node = new DOMParser().parseFromString(svg, 'image/svg+xml').documentElement
  let width = Number.parseFloat(node.getAttribute('width') ?? '')
  let height = Number.parseFloat(node.getAttribute('height') ?? '')
  const viewBox = node.getAttribute('viewBox')
  if ((!width || !height) && viewBox) {
    const parts = viewBox.split(/[\s,]+/).map(Number)
    width = parts[2]
    height = parts[3]
  }
  if (!width || !height) {
    width = 800
    height = 600
  }
  const image = new Image()
  await new Promise<void>((resolve, reject) => {
    image.onload = () => resolve()
    image.onerror = () => reject(new Error('SVG 无法栅格化'))
    image.src = 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(svg)
  })
  const canvas = document.createElement('canvas')
  canvas.width = Math.ceil(width * scale)
  canvas.height = Math.ceil(height * scale)
  const context = canvas.getContext('2d')
  if (!context) {
    return null
  }
  context.fillStyle = '#ffffff'
  context.fillRect(0, 0, canvas.width, canvas.height)
  context.scale(scale, scale)
  context.drawImage(image, 0, 0, width, height)
  return await new Promise((resolve) => canvas.toBlob((blob) => resolve(blob), 'image/png'))
}

/** 触发浏览器下载。 */
function download(filename: string, blob: Blob) {
  const url = URL.createObjectURL(blob)
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = filename
  anchor.click()
  URL.revokeObjectURL(url)
}

/**
 * 流程图编辑器（Mermaid）：左边写 Mermaid 文本（flowchart / sequenceDiagram / classDiagram…），
 * 右边实时出图。只读时只显示图。
 *
 * <p>mermaid 体积很大，这里**按需动态加载**（只在打开「流程图」类文档时才下载这块 chunk）。</p>
 *
 * <p><b>H-16 画板增强</b>：① **撤销 / 重做**（Ctrl/Cmd+Z、Ctrl+Shift+Z、Ctrl+Y；输入按 500ms 停顿
 * 归并为一步）；② **导出**——把当前渲染图存为 **SVG** 或 **PNG**（2× 白底，清晰可贴文档）。
 * 「多张」由文档树承载（一个文档即一张画板）。</p>
 */
export default function DrawEditor({ value, onChange, readOnly }: DocEditorProps) {
  const reactId = useId()
  const [svg, setSvg] = useState('')
  const [error, setError] = useState('')
  const renderSeq = useRef(0)

  // 撤销 / 重做：history 是「检查点」，draft 是当前未提交的输入（停顿后并入 history）
  const history = useRef<string[]>([value])
  const pointer = useRef(0)
  const draft = useRef<string | null>(null)
  const timer = useRef<number | null>(null)
  const emitted = useRef(value)   // 由本组件最后发出的值（用于区分「外部换文档」）
  const [, bump] = useState(0)    // 只为刷新按钮可用态

  const render = useCallback(async (text: string) => {
    const seq = ++renderSeq.current
    try {
      const mermaid = (await import('mermaid')).default
      mermaid.initialize({ startOnLoad: false, theme: 'default' })
      const { svg: out } = await mermaid.render(`mmd-${reactId.replace(/[:]/g, '')}-${seq}`,
        text || 'graph TD\n  A[空]')
      if (seq === renderSeq.current) {
        setSvg(out)
        setError('')
      }
    } catch (cause) {
      if (seq === renderSeq.current) {
        setError((cause as Error).message)
      }
    }
  }, [reactId])

  useEffect(() => { void render(value) }, [value, render])

  // 外部把 value 换成别的内容（切换文档 / 载入）→ 重置历史
  useEffect(() => {
    if (value !== emitted.current && value !== history.current[pointer.current]) {
      history.current = [value]
      pointer.current = 0
      draft.current = null
      emitted.current = value
      bump((n) => n + 1)
    }
  }, [value])

  /** 把当前未提交的输入并入历史（按检查点）。 */
  function commit() {
    if (timer.current !== null) {
      window.clearTimeout(timer.current)
      timer.current = null
    }
    if (draft.current === null) {
      return
    }
    const next = draft.current
    draft.current = null
    if (next === history.current[pointer.current]) {
      return
    }
    history.current = history.current.slice(0, pointer.current + 1)
    history.current.push(next)
    pointer.current = history.current.length - 1
  }

  function handleChange(next: string) {
    draft.current = next
    emitted.current = next
    onChange(next)                     // 立即反映到父（右侧实时出图）
    if (timer.current !== null) {
      window.clearTimeout(timer.current)
    }
    timer.current = window.setTimeout(() => { commit(); bump((n) => n + 1) }, 500)
    bump((n) => n + 1)
  }

  function undo() {
    commit()
    if (pointer.current > 0) {
      pointer.current -= 1
      emitted.current = history.current[pointer.current]
      onChange(history.current[pointer.current])
    }
    bump((n) => n + 1)
  }

  function redo() {
    commit()
    if (pointer.current < history.current.length - 1) {
      pointer.current += 1
      emitted.current = history.current[pointer.current]
      onChange(history.current[pointer.current])
    }
    bump((n) => n + 1)
  }

  function onKeyDown(event: ReactKeyboardEvent<HTMLTextAreaElement>) {
    const mod = event.ctrlKey || event.metaKey
    // `event.key` 可能是 undefined（同 MenuSearch 的踩坑）——兜底，免得撤销/重做快捷键抛错
    const key = (event.key ?? '').toLowerCase()
    if (mod && key === 'z') {
      event.preventDefault()
      if (event.shiftKey) {
        redo()
      } else {
        undo()
      }
    } else if (mod && key === 'y') {
      event.preventDefault()
      redo()
    }
  }

  function exportSvg() {
    if (!svg) {
      message.warning('还没有可导出的图')
      return
    }
    download('diagram.svg', new Blob([svg], { type: 'image/svg+xml;charset=utf-8' }))
  }

  async function exportPng() {
    if (!svg) {
      message.warning('还没有可导出的图')
      return
    }
    try {
      const blob = await svgToPng(svg)
      if (blob) {
        download('diagram.png', blob)
      } else {
        message.error('导出 PNG 失败')
      }
    } catch (cause) {
      showError(cause)
    }
  }

  if (readOnly) {
    return (
      <div style={{ display: 'flex', justifyContent: 'center' }}>
        {error ? <pre style={{ color: '#cf1322' }}>{error}</pre> : <div dangerouslySetInnerHTML={{ __html: svg }} />}
      </div>
    )
  }

  const canUndo = pointer.current > 0 || draft.current !== null
  const canRedo = pointer.current < history.current.length - 1

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 8, height: '100%', minHeight: 0 }}>
      <Space size={8}>
        <Tooltip title="撤销（Ctrl/Cmd+Z）">
          <Button size="small" icon={<UndoOutlined />} disabled={!canUndo} onClick={undo}>撤销</Button>
        </Tooltip>
        <Tooltip title="重做（Ctrl/Cmd+Shift+Z）">
          <Button size="small" icon={<RedoOutlined />} disabled={!canRedo} onClick={redo}>重做</Button>
        </Tooltip>
        <Button size="small" icon={<DownloadOutlined />} onClick={exportSvg}>导出 SVG</Button>
        <Button size="small" icon={<FileImageOutlined />} onClick={() => void exportPng()}>导出 PNG</Button>
      </Space>
      <div style={{ display: 'flex', gap: 12, flex: 1, minHeight: 0 }}>
        <textarea
          value={value}
          onChange={(event) => handleChange(event.target.value)}
          onKeyDown={onKeyDown}
          spellCheck={false}
          style={{
            width: '46%', height: '100%', resize: 'none', padding: 12, fontFamily: 'monospace',
            fontSize: 13, lineHeight: 1.6, border: '1px solid #f0f0f0', borderRadius: 8, outline: 'none',
          }}
        />
        <div style={{ flex: 1, overflow: 'auto', border: '1px solid #f0f0f0', borderRadius: 8, padding: 12 }}>
          {error
            ? <pre style={{ color: '#cf1322', whiteSpace: 'pre-wrap' }}>{error}</pre>
            : <div dangerouslySetInnerHTML={{ __html: svg }} />}
        </div>
      </div>
    </div>
  )
}
