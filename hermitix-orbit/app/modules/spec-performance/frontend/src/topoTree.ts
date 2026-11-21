/**
 * **监控拓扑树**的共用小件（S-198）。
 *
 * <p>后端 `GET …/monitor-topology` 回的是**扁平行**（每行带 `parentId`），前端多处要把它
 * 拼成树或算路径标签——放这里**一处定义**，免得每个页面各写一份走法。</p>
 */
export interface TopoRow {
  id: number
  parentId?: number | null
  /** 层级标签（系统 / 模块 / 主机…；自由文本，可能为空） */
  kind?: string
  name: string
}

/** antd `TreeSelect` 的节点形状。 */
export interface TopoTreeNode {
  value: number
  title: string
  children?: TopoTreeNode[]
}

/** 节点显示名：`层级·名称`（层级缺省时只回名称）。 */
export function topoNodeLabel(row: TopoRow): string {
  return row.kind ? `${row.kind}·${row.name}` : row.name
}

/** 扁平行 → `TreeSelect` 的树（按 `parentId` 归并；父节点缺失的当根）。 */
export function toTreeSelectData(rows: TopoRow[]): TopoTreeNode[] {
  const byId = new Map<number, TopoTreeNode>()
  rows.forEach((row) => byId.set(row.id, { value: row.id, title: topoNodeLabel(row) }))
  const roots: TopoTreeNode[] = []
  rows.forEach((row) => {
    const node = byId.get(row.id)
    if (node === undefined) {
      return
    }
    const parent = row.parentId == null ? undefined : byId.get(row.parentId)
    if (parent === undefined) {
      roots.push(node)
    } else {
      if (parent.children === undefined) {
        parent.children = []
      }
      parent.children.push(node)
    }
  })
  return roots
}

/** 从根到该节点的路径标签，如 `核心账务系统 / 模块·支付 / 主机·10.1.13.63`。 */
export function topoPathLabel(id: number, rows: TopoRow[]): string {
  const byId = new Map(rows.map((row) => [row.id, row]))
  const parts: string[] = []
  let cursor = byId.get(id)
  let guard = 0
  while (cursor !== undefined && guard++ < 100) {
    parts.unshift(topoNodeLabel(cursor))
    cursor = cursor.parentId == null ? undefined : byId.get(cursor.parentId)
  }
  return parts.join(' / ')
}
