/**
 * 列表页「列设置」的本地持久化。
 *
 * <p>键含<b>页面标识</b>与<b>用户 id</b>：不同页面的列设置互不影响，同一页不同用户的
 * 勾选也互不可见（需求 D-3 的要求）。用户 id 而非用户名入键——改昵称/用户名不会丢已存的设置。</p>
 *
 * <p>只存「隐藏了哪些列」而不存完整勾选状态：列定义演进（新增列、改名）后，
 * 新列默认显示，无需迁移；残留的失效 key 在读取时被结构校验剔除。</p>
 */
import type { DataTableColumn } from './DataTable'

/** 存储键前缀（与令牌 `hermitix-orbit.token`、工作空间 `hermitix-orbit.workspace` 同族） */
const KEY_PREFIX = 'hermitix-orbit.table.'

/** 列设置键里用户缺省时的兜底段（未登录或宿主未注入 user 的极端情形，仍能按页隔离） */
const ANONYMOUS = 'anonymous'

/** 拼出某页某用户的列设置键 */
export function tableStorageKey(tableKey: string, userId?: number): string {
  return `${KEY_PREFIX}${tableKey}.${userId ?? ANONYMOUS}`
}

/**
 * 读取隐藏列的 key 集合。
 *
 * <p>做两层防御：JSON 解析失败按「无设置」处理（坏数据不崩页面）；
 * 只保留仍存在于当前列定义里的 key——列被删掉后，存储里残留的旧 key 自动失效。</p>
 *
 * @param columns 当前列定义（用于校验存储里的 key 是否仍有效）
 * @returns 需要隐藏的列 key 数组；无记录或解析失败时为空数组
 */
export function loadHiddenKeys<T>(tableKey: string, userId: number | undefined, columns: DataTableColumn<T>[]): string[] {
  let stored: unknown
  try {
    stored = JSON.parse(localStorage.getItem(tableStorageKey(tableKey, userId)) ?? 'null')
  } catch {
    return []
  }
  if (stored === null || typeof stored !== 'object') {
    return []
  }
  const hidden = (stored as { hidden?: unknown }).hidden
  if (!Array.isArray(hidden)) {
    return []
  }
  const valid = new Set(columns.map((column) => columnKey(column)))
  return hidden.filter((key): key is string => typeof key === 'string' && valid.has(key))
}

/** 写入隐藏列集合。隐私模式等 localStorage 被禁用的环境里静默降级（列设置不持久，但页面可用） */
export function saveHiddenKeys(tableKey: string, userId: number | undefined, hidden: string[]): void {
  try {
    // 与「视图模式」共存于同一条记录：合并写，别把 view 抹掉
    const stored = readRecord(tableKey, userId)
    localStorage.setItem(tableStorageKey(tableKey, userId), JSON.stringify({ ...stored, hidden }))
  } catch {
    /* 忽略：见方法注释 */
  }
}

/** 列表展示模式：`list` = 表格，`tile` = 平铺卡片 */
export type TableViewMode = 'list' | 'tile'

/** 读取该页该用户的展示模式（无记录 / 坏数据 → 表格）。 */
export function loadViewMode(tableKey: string, userId: number | undefined): TableViewMode {
  return readRecord(tableKey, userId).view === 'tile' ? 'tile' : 'list'
}

/** 写入展示模式（同样合并进那条记录）。 */
export function saveViewMode(tableKey: string, userId: number | undefined, view: TableViewMode): void {
  try {
    const stored = readRecord(tableKey, userId)
    localStorage.setItem(tableStorageKey(tableKey, userId), JSON.stringify({ ...stored, view }))
  } catch {
    /* 忽略：同 saveHiddenKeys */
  }
}

/** 读整条记录（解析失败或无记录时给空对象）。 */
function readRecord(tableKey: string, userId: number | undefined): Record<string, unknown> {
  try {
    const stored = JSON.parse(localStorage.getItem(tableStorageKey(tableKey, userId)) ?? 'null')
    return stored !== null && typeof stored === 'object' ? (stored as Record<string, unknown>) : {}
  } catch {
    return {}
  }
}

/** 删除该页该用户的列设置（「恢复默认」用） */
export function clearHiddenKeys(tableKey: string, userId: number | undefined): void {
  try {
    localStorage.removeItem(tableStorageKey(tableKey, userId))
  } catch {
    /* 忽略：同 saveHiddenKeys */
  }
}

/** 列的唯一 key：与 antd 内部取列 key 的规则一致（`key ?? dataIndex`） */
export function columnKey<T>(column: DataTableColumn<T>): string {
  if (column.key !== undefined && column.key !== null) {
    return String(column.key)
  }
  return String(column.dataIndex ?? column.title ?? '')
}
