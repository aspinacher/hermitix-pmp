import { Empty } from 'antd'
import type { DocEditorProps } from './docTypes'
import MarkdownEditor from './editors/MarkdownEditor'
import TableEditor from './editors/TableEditor'
import MindMapEditor from './editors/MindMapEditor'
import SurveyEditor from './editors/SurveyEditor'
import DrawEditor from './editors/DrawEditor'

/**
 * 按文档类型渲染正文：编辑器（可改）与分享页（只读）共用这一个入口。
 * 要加新类型：`docTypes.ts` 注册 + 这里加一个分支。
 */
export default function DocBody({ kind, ...rest }: DocEditorProps & { kind?: string }) {
  switch (kind) {
    case 'TABLE':
      return <TableEditor {...rest} />
    case 'MINDMAP':
      return <MindMapEditor {...rest} />
    case 'SURVEY':
      return <SurveyEditor {...rest} />
    case 'DRAW':
      return <DrawEditor {...rest} />
    case 'MARKDOWN':
      return <MarkdownEditor {...rest} />
    default:
      return <Empty description={`未知文档类型：${kind ?? ''}`} />
  }
}
