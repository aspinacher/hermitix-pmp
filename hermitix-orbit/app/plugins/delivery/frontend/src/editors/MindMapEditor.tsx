import { useEffect, useRef, useState } from 'react'
import { Alert, Input } from 'antd'
import type { DocEditorProps } from '../docTypes'

/**
 * 思维导图编辑器（simple-mind-map）：中心主题 + 分支，可拖拽 / 增删节点。
 * 正文存 JSON（该库的数据结构）。若初始化失败，回落成一个 JSON 文本框，保证类型仍可用。
 *
 * <p>simple-mind-map 体积较大，这里**按需动态加载**（只在打开「思维导图」类文档时才下载）。</p>
 */
const DEFAULT_DATA = { data: { text: '中心主题' }, children: [] as unknown[] }

export default function MindMapEditor({ value, onChange, readOnly }: DocEditorProps) {
  const elRef = useRef<HTMLDivElement>(null)
  const onChangeRef = useRef(onChange)
  onChangeRef.current = onChange
  const [failed, setFailed] = useState(false)

  useEffect(() => {
    let cancelled = false
    let mindMap: { on: (event: string, handler: (data: unknown) => void) => void; destroy: () => void } | null = null
    void (async () => {
      try {
        const [{ default: MindMap }] = await Promise.all([
          import('simple-mind-map'),
          import('simple-mind-map/dist/simpleMindMap.esm.css'),
        ])
        if (cancelled || !elRef.current) {
          return
        }
        let data: unknown = DEFAULT_DATA
        try {
          data = JSON.parse(value || '') || DEFAULT_DATA
        } catch {
          data = DEFAULT_DATA
        }
        const instance = new MindMap({ el: elRef.current, data, readonly: readOnly, theme: 'default' })
        instance.on('data_change', (next: unknown) => onChangeRef.current(JSON.stringify(next)))
        mindMap = instance
      } catch {
        if (!cancelled) {
          setFailed(true)
        }
      }
    })()
    // 只在挂载时初始化一次；后续编辑由库自己维护，避免每次输入都重建
    return () => {
      cancelled = true
      mindMap?.destroy()
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  if (failed) {
    return (
      <div>
        <Alert type="warning" showIcon message="思维导图组件加载失败，已回落为 JSON 编辑" style={{ marginBottom: 8 }} />
        <Input.TextArea value={value} readOnly={readOnly} rows={12} style={{ fontFamily: 'monospace' }}
          onChange={(event) => onChange(event.target.value)} />
      </div>
    )
  }
  return <div ref={elRef} style={{ width: '100%', height: '100%', border: '1px solid #f0f0f0', borderRadius: 8 }} />
}
