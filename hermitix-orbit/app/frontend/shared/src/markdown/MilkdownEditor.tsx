import { useRef } from 'react'
import { Milkdown, MilkdownProvider, useEditor } from '@milkdown/react'
import { Editor, rootCtx, defaultValueCtx } from '@milkdown/core'
import { commonmark } from '@milkdown/preset-commonmark'
import { gfm } from '@milkdown/preset-gfm'
import { listener, listenerCtx } from '@milkdown/plugin-listener'

/** Milkdown 编辑器（Markdown 原生 WYSIWYG）：commonmark + GFM（表格 / 任务列表 / 删除线）。 */
export interface MilkdownEditorProps {
  value?: string
  onChange?: (value: string) => void
}

const CSS = `
.hermitix-orbit-milkdown { height: 100%; overflow: auto; border: 1px solid #e5e7eb; border-radius: 8px; transition: border-color .2s, box-shadow .2s; }
.hermitix-orbit-milkdown:focus-within { border-color: #4096ff; box-shadow: 0 0 0 2px rgba(5,145,255,.1); }
.hermitix-orbit-milkdown .milkdown { height: 100%; }
.hermitix-orbit-milkdown .ProseMirror { min-height: 100%; padding: 12px 14px; outline: none; font-size: 14px; line-height: 1.7; }
.hermitix-orbit-milkdown .ProseMirror p { margin: 0 0 8px; }
.hermitix-orbit-milkdown .ProseMirror h1 { font-size: 1.6em; margin: 12px 0 8px; }
.hermitix-orbit-milkdown .ProseMirror h2 { font-size: 1.4em; margin: 12px 0 8px; }
.hermitix-orbit-milkdown .ProseMirror h3 { font-size: 1.2em; margin: 10px 0 6px; }
.hermitix-orbit-milkdown .ProseMirror ul, .hermitix-orbit-milkdown .ProseMirror ol { padding-left: 22px; margin: 0 0 8px; }
.hermitix-orbit-milkdown .ProseMirror blockquote { border-left: 3px solid #d9d9d9; margin: 0 0 8px; padding-left: 12px; color: #666; }
.hermitix-orbit-milkdown .ProseMirror pre { background: #f6f8fa; border-radius: 6px; padding: 10px 12px; overflow: auto; }
.hermitix-orbit-milkdown .ProseMirror code { background: rgba(175,184,193,.16); border-radius: 4px; padding: 1px 5px; }
.hermitix-orbit-milkdown .ProseMirror pre code { background: none; padding: 0; }
.hermitix-orbit-milkdown .ProseMirror table { border-collapse: collapse; margin: 0 0 8px; }
.hermitix-orbit-milkdown .ProseMirror th, .hermitix-orbit-milkdown .ProseMirror td { border: 1px solid #e5e7eb; padding: 4px 10px; }
.hermitix-orbit-milkdown .ProseMirror img { max-width: 100%; }
`

function Inner({ value, onChange }: MilkdownEditorProps) {
  const onChangeRef = useRef(onChange)
  onChangeRef.current = onChange

  useEditor((root) => {
    return Editor.make()
      .config((ctx) => {
        ctx.set(rootCtx, root)
        ctx.set(defaultValueCtx, value ?? '')
        ctx.get(listenerCtx).markdownUpdated((_, markdown) => onChangeRef.current?.(markdown))
      })
      .use(commonmark)
      .use(gfm)
      .use(listener)
    // 只在挂载时初始化（外部 value 变化靠上层重挂；模态用 destroyOnHidden 保证换记录即重挂）
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  return <Milkdown />
}

export default function MilkdownEditor(props: MilkdownEditorProps) {
  return (
    <MilkdownProvider>
      <div className="hermitix-orbit-milkdown">
        <style>{CSS}</style>
        <Inner {...props} />
      </div>
    </MilkdownProvider>
  )
}
