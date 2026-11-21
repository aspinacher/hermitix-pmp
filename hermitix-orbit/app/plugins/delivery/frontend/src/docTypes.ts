import type { ReactNode } from 'react'

/**
 * 文档类型注册表：类型 key 与后端 `doc_meta.kind` 一致（`DocSupport.KINDS`）。
 *
 * <p>每种类型有自己的编辑器组件与「新建时的默认内容」。要加一种类型：这里加一项 + 写一个编辑器 +
 * 后端 `DocSupport.KINDS` 加一个 key。正文统一存在 `doc_document.content`（Markdown 存文本，其余存 JSON）。</p>
 */
export type DocKind = 'MARKDOWN' | 'TABLE' | 'MINDMAP' | 'SURVEY' | 'DRAW'

/** 文档编辑器的统一入参：受控值 + 变更回调（只读时用于分享页预览）。 */
export interface DocEditorProps {
  value: string
  onChange: (value: string) => void
  readOnly?: boolean
}

export interface DocTypeMeta {
  kind: DocKind
  label: string
  hint: string
  /** 新建时的默认正文 */
  defaultContent: string
  /** 列表里的类型标签颜色 */
  color: string
  icon: ReactNode
}

export const DOC_TYPES: DocTypeMeta[] = [
  {
    kind: 'MARKDOWN', label: 'Markdown', color: 'blue',
    hint: 'Markdown 正文，左右分栏编辑 + 实时预览',
    defaultContent: '# 新文档\n\n开始写吧。\n',
    icon: null,
  },
  {
    kind: 'TABLE', label: '表格', color: 'green',
    hint: '简单表格：加行 / 加列、单元格直接编辑',
    defaultContent: JSON.stringify({ header: ['列 1', '列 2'], rows: [['', ''], ['', '']] }),
    icon: null,
  },
  {
    kind: 'MINDMAP', label: '思维导图', color: 'purple',
    hint: '思维导图：中心主题 + 分支，可拖拽',
    defaultContent: JSON.stringify({ data: { text: '中心主题' }, children: [] }),
    icon: null,
  },
  {
    kind: 'SURVEY', label: '问卷调查', color: 'orange',
    hint: '问卷：题目 + 选项，导出填写结果',
    defaultContent: JSON.stringify({
      title: '问卷', elements: [{ type: 'text', name: 'q1', title: '第一题' }],
    }),
    icon: null,
  },
  {
    kind: 'DRAW', label: '流程图', color: 'cyan',
    hint: 'Mermaid 流程图 / 时序图 / 类图：写文本出图',
    defaultContent: 'graph TD\n  A[开始] --> B[结束]\n',
    icon: null,
  },
]

export const DOC_TYPE_MAP: Record<string, DocTypeMeta> = Object.fromEntries(
  DOC_TYPES.map((item) => [item.kind, item]),
)

/** 类型的中文名（列表 / 分享页展示）；没登记的按原样回显。 */
export function docTypeLabel(kind?: string): string {
  return (kind && DOC_TYPE_MAP[kind]?.label) || kind || 'Markdown'
}

/** 一篇文档（列表 / 详情 / 分享页共用）。 */
export interface Doc {
  id: number
  title: string
  content?: string
  creator?: string
  createTime?: string
  updateTime?: string
  /** 文档类型（doc_meta.kind），缺省 MARKDOWN */
  kind?: string
  /** 父文档 id（null=顶层）——文档树用 */
  parentId?: number | null
}

/**
 * 文档树的一行（扁平，前端拼树）。`workType` 只在「当前项目」查看方式下有值——
 * 那是把各工作类型的文档聚合来看，得标出每篇属于哪个类型。
 */
export interface DocNode {
  id: number
  title: string
  kind?: string
  parentId?: number | null
  orderIndex?: number
  creator?: string
  updateTime?: string
  workType?: string | null
}

