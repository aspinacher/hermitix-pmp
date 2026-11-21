import { MarkdownEditor, MarkdownView } from '@hermitix-orbit/plugin-ui'

/**
 * 便签的 **Markdown 支持**：正文按 Markdown 渲染 / 编辑——**统一走 `@hermitix-orbit/plugin-ui` 的门面**
 * （与项目文档、知识库、缺陷等同一套引擎），不再各写一份 ByteMD。
 */
export function NoteMarkdown({ content }: { content?: string }) {
  return <MarkdownView value={content ?? ''} compact />
}

/** 便签正文的 Markdown 编辑器（写便签）——便签格子小，用较小的编辑区。 */
export function NoteMarkdownEditor({ value, onChange }: { value: string; onChange: (value: string) => void }) {
  // 不写死高度：门面在 Modal 内自动用紧凑档（S-82），整页形态回 58vh
  return <MarkdownEditor value={value} onChange={onChange} />
}
