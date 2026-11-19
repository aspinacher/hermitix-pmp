import { Fragment, useCallback, useMemo, useRef, useState, type ReactNode } from 'react'
import { Button, Checkbox, Input, Pagination, Popover, Segmented, Space, Table, Tooltip, Typography } from 'antd'
import { AppstoreOutlined, SettingOutlined, UnorderedListOutlined } from '@ant-design/icons'
import type { ColumnsType, ColumnType, TableProps } from 'antd/es/table'
import {
  clearHiddenKeys, columnKey, loadHiddenKeys, loadViewMode, saveHiddenKeys, saveViewMode,
  type TableViewMode,
} from './table-storage'
import { Dash, TileGrid, valueOf } from './tile-view'

/**
 * 共享列表组件：给所有列表页统一提供四样能力（需求 D）——本地排序、拖列宽、
 * 列设置（选显示哪些列，持久化）、搜索；并统一空值显示为「—」（需求 H）。
 *
 * <p><b>为什么放在契约包里</b>：21 个列表页各写一套排序/列宽/列设置不现实，
 * 由 `@hermitix-orbit/plugin-ui` 提供一份实现，宿主与插件页面共用（这是契约包从
 * 「只有类型」变为「类型 + 共享 UI 组件」的有意变更）。</p>
 *
 * <p><b>排序</b>用 antd 原生 sorter（非受控，重进页面即还原默认序）；
 * <b>列宽拖动</b>手写实现（antd 6 无内建能力，引第三方库仍需自己写宽度映射与拼装，不划算）；
 * <b>列设置</b>以 `key ?? dataIndex` 寻址，因此<b>每列必须有稳定的 key 或 dataIndex</b>；
 * <b>空值兜底</b>只认 `null / undefined / ''`——数字 0 与 false 不是空值，必须原样显示。</p>
 *
 * <p><b>已知限制</b>：组件占用 `components.header.cell`（拖动手柄），页面上自定义的
 * `onHeaderCell` 会被覆盖。</p>
 */

/** 列定义：antd 列 + 本组件扩展。老列定义零改动即可迁入（扩展项全部可选） */
export type DataTableColumn<T> = ColumnType<T> & {
  /** 可拖宽；缺省 true。fixed 列（操作列）应显式 false，避免与固定布局纠缠 */
  resizable?: boolean
  /** 初始即隐藏（用户仍可在列设置里勾回） */
  defaultHidden?: boolean
  /** 不可隐藏（操作列这类）；列设置面板中该项置灰 */
  alwaysShow?: boolean
  /**
   * 排序：true = 按 dataIndex 智能比较（数字按值、其余字符串按 zh 区域、空值排最后）；
   * 传函数 = 直接作为 antd sorter（无 dataIndex 的计算列用，如「测试记录」条数列）
   */
  sortable?: boolean | ((a: T, b: T) => number)
  /**
   * 最小宽度（px）。**本组件据此自动算 scroll.x**，见 DEFAULT_MIN_WIDTH。
   *
   * 没有显式 width 的列（如「项目」这种两行文字列）应该给 minWidth——
   * 否则按兜底值算，窄容器下仍可能被压得难认。
   */
  minWidth?: number
}

/**
 * 无显式宽度列的兜底宽度（px）。
 *
 * 调过：120 对纯枚举/短文本列够，但对「项目名 + slug」这类两行文字的列偏窄，
 * 那些列已由页面给 minWidth。改这个值会同时影响全部无 width 列，需谨慎。
 */
const DEFAULT_MIN_WIDTH = 120

/** 搜索配置：给 localFields 即本地过滤；给 onKeyword 则交给页面发请求（后端分页页） */
export interface DataTableSearch<T> {
  placeholder?: string
  /** 本地包含匹配的字段（dataIndex 字符串或取值函数）。给了它，输入即过滤 dataSource */
  localFields?: (string | ((row: T) => string))[]
  /** 关键词回调（回车/搜索按钮触发）——页面自己发请求，如 setPageNum(1); setKeyword(kw) */
  onKeyword?: (keyword: string) => void
}

export interface DataTableProps<T> extends Omit<TableProps<T>, 'columns' | 'components'> {
  /** 页面唯一键（如 'perf.scenarios'）：列设置存储键的主体 */
  tableKey: string
  /** 当前用户（宿主注入）：拼进存储键，实现按用户隔离 */
  user?: { userId: number; username: string }
  columns: DataTableColumn<T>[]
  search?: DataTableSearch<T>
}

/** 智能比较：数字按值、其余按 zh 字符串、空值一律排最后（升序与降序都排最后） */
function smartCompare(a: unknown, b: unknown): number {
  const aEmpty = a === null || a === undefined || a === ''
  const bEmpty = b === null || b === undefined || b === ''
  if (aEmpty && bEmpty) return 0
  if (aEmpty) return 1
  if (bEmpty) return -1
  if (typeof a === 'number' && typeof b === 'number') return a - b
  return String(a).localeCompare(String(b), 'zh')
}

/**
 * 空值兜底包装：调用页面原 render（或默认取 dataIndex 值），
 * 结果为空时渲染「—」。render 返回 RenderedCell 对象（{children, props}）时透传不深改。
 */
function withEmptyFallback<T>(column: DataTableColumn<T>): ColumnType<T> {
  const { render, dataIndex } = column
  return {
    ...column,
    render: (value: unknown, row: T, index: number) => {
      const result = render
        ? render(value, row, index)
        : (valueOf(row, dataIndex) as ReactNode)
      // RenderedCell 形态：只兜 children，保留单元格 props
      if (result !== null && typeof result === 'object' && 'children' in result) {
        const cell = result as { children: ReactNode; [key: string]: unknown }
        return { ...cell, children: cell.children ?? <Dash /> }
      }
      return result === null || result === undefined || result === '' ? <Dash /> : result
    },
  }
}

/** 合并页面列 → antd 列：排序注入、空值兜底、显隐过滤 */
function mergeColumns<T>(columns: DataTableColumn<T>[], hiddenKeys: Set<string>): ColumnType<T>[] {
  const merged: ColumnType<T>[] = []
  for (const column of columns) {
    if (hiddenKeys.has(columnKey(column))) {
      continue
    }
    const withSort: DataTableColumn<T> = { ...column }
    if (column.sortable === true) {
      withSort.sorter = (a, b) => smartCompare(valueOf(a, column.dataIndex), valueOf(b, column.dataIndex))
    } else if (typeof column.sortable === 'function') {
      withSort.sorter = column.sortable
    }
    // 无显式宽度的列超宽时省略号，而不是把列撑开/压裂。
    // fixed 列（操作列）除外——按钮必须完整可见，宁可横向滚动。
    if (column.width === undefined && column.fixed !== 'right' && column.fixed !== true) {
      withSort.ellipsis = column.ellipsis ?? true
    }
    merged.push(withEmptyFallback(withSort))
  }
  return merged
}

/** 列设置面板内容：列勾选（竖排）+ 恢复默认 */
function ColumnSettingsPanel<T>(props: {
  columns: DataTableColumn<T>[]
  hiddenKeys: string[]
  onChange: (next: string[]) => void
  onReset: () => void
}) {
  const { columns, hiddenKeys, onChange, onReset } = props
  const visible = columns.map((column) => columnKey(column)).filter((key) => !hiddenKeys.includes(key))
  const visibleNonPinned = visible.filter((key, index) => {
    const column = columns.find((item) => columnKey(item) === key)
    return !(column?.alwaysShow ?? false) || index >= 0
  })
  // 仅剩一个可勾选项时也置灰，避免把表隐藏成空壳
  const lastRemaining = visibleNonPinned.length <= 1

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 4, minWidth: 160 }}>
      {columns.map((column) => {
        const key = columnKey(column)
        const checked = !hiddenKeys.includes(key)
        const pinned = column.alwaysShow ?? false
        const disabled = pinned || (checked && lastRemaining)
        return (
          <Checkbox
            key={key}
            checked={checked}
            disabled={disabled}
            onChange={() =>
              onChange(checked ? [...hiddenKeys, key] : hiddenKeys.filter((item) => item !== key))
            }
          >
            {column.title as ReactNode}
          </Checkbox>
        )
      })}
      <Typography.Link
        style={{ alignSelf: 'flex-start', marginTop: 4 }}
        onClick={onReset}
      >
        恢复默认
      </Typography.Link>
    </div>
  )
}

/**
 * 可拖宽的表头单元格：th 右侧一个 6px 手柄，onMouseDown 后在 window 上监听
 * mousemove/mouseup。拖动中直接 setState 宽度（每帧一次渲染，列表页 20 行/页的
 * 规模实测无性能与告警问题；若将来出现大表，再优化为拖动中直改 colgroup）。
 */
function ResizableHeaderCell({ width, minWidth, colKey, widths, setWidths, ...rest }: {
  width?: number | string
  minWidth?: number
  colKey?: string
  widths: Record<string, number>
  setWidths: (next: Record<string, number>) => void
} & React.ThHTMLAttributes<HTMLElement>) {
  const draggingRef = useRef<{ startX: number; startWidth: number } | null>(null)

  const onMouseDown = useCallback(
    (event: React.MouseEvent) => {
      if (colKey === undefined) return
      const start = Math.round(Number(width) ?? 0)
      if (!start) return
      event.preventDefault()
      event.stopPropagation()
      draggingRef.current = { startX: event.clientX, startWidth: start }
      const onMove = (move: MouseEvent) => {
        const drag = draggingRef.current
        if (!drag) return
        const next = Math.max(minWidth ?? 60, drag.startWidth + move.clientX - drag.startX)
        setWidths({ ...widths, [colKey]: next })
      }
      const onUp = () => {
        draggingRef.current = null
        window.removeEventListener('mousemove', onMove)
        window.removeEventListener('mouseup', onUp)
        document.body.style.userSelect = ''
        document.body.style.cursor = ''
      }
      window.addEventListener('mousemove', onMove)
      window.addEventListener('mouseup', onUp)
      // 拖动中禁选中文本，光标保持列调整形态
      document.body.style.userSelect = 'none'
      document.body.style.cursor = 'col-resize'
    },
    [colKey, width, minWidth, widths, setWidths],
  )

  return (
    <th {...rest}>
      {rest.children as ReactNode}
      <span
        onMouseDown={onMouseDown}
        style={{
          position: 'absolute', right: -3, top: 0, bottom: 0, width: 6,
          cursor: 'col-resize', zIndex: 1,
        }}
      />
    </th>
  )
}

/** 渲染入口：工具栏（搜索 + 列设置）+ antd Table */
export function DataTable<T>(props: DataTableProps<T>) {
  const { tableKey, user, columns, search, ...tableProps } = props
  const userId = user?.userId

  // 隐藏列：初始 = 存储里的隐藏集 ∪ 列定义的 defaultHidden（后者只在无存储记录时生效，
  // 用「是否读到过存储」区分——loadHiddenKeys 读不到返回 []，无法区分「全显示」与「无记录」，
  // 因此 defaultHidden 的合并在存储为空时也执行，等价于首次访问的缺省态）
  const [hiddenKeys, setHiddenKeys] = useState<string[]>(() =>
    loadHiddenKeys(tableKey, userId, columns),
  )
  const hasStoredRef = useRef<boolean>(false)
  if (!hasStoredRef.current) {
    hasStoredRef.current = true
    const defaults = columns.filter((column) => column.defaultHidden).map((column) => columnKey(column))
    if (defaults.length > 0 && hiddenKeys.length === 0) {
      setHiddenKeys(defaults)
    }
  }
  const [keyword, setKeyword] = useState('')
  const [widths, setWidths] = useState<Record<string, number>>({})
  const [settingsOpen, setSettingsOpen] = useState(false)
  /** 展示模式：表格 / 平铺（按页 + 用户持久化） */
  const [view, setView] = useState<TableViewMode>(() => loadViewMode(tableKey, userId))
  const [tilePage, setTilePage] = useState(1)

  const hiddenSet = useMemo(() => new Set(hiddenKeys), [hiddenKeys])
  const visibleColumns = useMemo(
    () => columns.filter((column) => !hiddenSet.has(columnKey(column))),
    [columns, hiddenSet],
  )

  /** 本地搜索：只对给了 localFields 的页生效；与页面自己传入的 dataSource 叠加 */
  const searched = useMemo(() => {
    const fields = search?.localFields
    if (!fields || !keyword.trim()) {
      return tableProps.dataSource
    }
    const text = keyword.trim().toLowerCase()
    return (tableProps.dataSource ?? []).filter((row) =>
      fields.some((field) =>
        // **两分支都先兜底**：函数型字段可能对某行返回 undefined，直接 .toLowerCase() 会
        // 「Cannot read properties of undefined」——列表搜索框一输入就炸（曾想当然只兜了字符串分支）
        String((typeof field === 'function' ? field(row) : valueOf(row, field)) ?? '').toLowerCase().includes(text),
      ),
    )
  }, [tableProps.dataSource, search?.localFields, keyword])

  // 平铺模式的分页：服务端分页页（受控 total + onChange）直接用当前这页；本地分页页自己切片
  const paginationConfig = tableProps.pagination
  const paginationObject = paginationConfig && typeof paginationConfig === 'object' ? paginationConfig : undefined
  const tilePageSize = paginationObject?.pageSize ?? 12
  const serverPaged = Boolean(paginationObject && 'total' in paginationObject
    && typeof paginationObject.onChange === 'function')
  const tileRows = useMemo(() => {
    const all = searched ?? []
    if (serverPaged) {
      return all
    }
    const start = (tilePage - 1) * tilePageSize
    return all.slice(start, start + tilePageSize)
  }, [searched, serverPaged, tilePage, tilePageSize])

  const onViewChange = useCallback((next: TableViewMode) => {
    setView(next)
    saveViewMode(tableKey, userId, next)
  }, [tableKey, userId])

  /**
   * 列宽合并：拖过的列用拖动后的宽度。一旦拖过任一列，scroll.x 切为「当前各列宽之和」
   * ——否则 table 布局会把容器富余宽度摊给各列，拖 A 列会压 B 列，拖动失去精确语义。
   */
  const finalColumns: ColumnsType<T> = useMemo(() => {
    const merged = mergeColumns(columns, hiddenSet)
    return merged.map((column) => {
      const key = columnKey(column as DataTableColumn<T>)
      const dragged = widths[key]
      return dragged ? { ...column, width: dragged } : column
    })
  }, [columns, hiddenSet, widths])

  /**
   * scroll.x 由**列定义推导**，不再依赖页面手传魔数。
   *
   * 每列取 拖拽后的宽度 ?? width ?? minWidth ?? DEFAULT_MIN_WIDTH，求和即总宽。
   * 这样做是因为手写魔数必然与列定义脱钩——列一多、一改，魔数不会跟着变，
   * antd 拿一个偏小的 x 去分，就把每列压扁（曾把项目名挤成一个字一行）。
   * 有显式 width 的列不受影响；总和大于容器时出现横向滚动条，这是正确表现。
   */
  const scroll = useMemo<TableProps<T>['scroll']>(() => {
    const total = finalColumns.reduce((sum, column) => {
      const source = column as DataTableColumn<T>
      const each = Number(source.width ?? source.minWidth ?? DEFAULT_MIN_WIDTH)
      return sum + (Number.isFinite(each) && each > 0 ? each : DEFAULT_MIN_WIDTH)
    }, 0)
    // 页面显式传的 scroll 仍受尊重：取两者较大值，避免有意的「更宽」被我们压回去
    const declared = Number(tableProps.scroll?.x ?? 0)
    return { ...tableProps.scroll, x: Math.max(total, declared) || undefined }
  }, [finalColumns, tableProps.scroll])

  /** 通过 onHeaderCell 把拖动所需的参数递给表头单元格（antd 官方 demo 同款通道） */
  const columnsWithHeaderCell = useMemo<ColumnsType<T>>(
    () =>
      finalColumns.map((column) => {
        const source = column as DataTableColumn<T>
        const key = columnKey(source)
        return {
          ...column,
          onHeaderCell: () => ({
            width: column.width,
            minWidth: column.minWidth,
            colKey: key,
            widths,
            setWidths,
          }),
        }
      }),
    [finalColumns, widths],
  )

  const components = useMemo(
    () => ({
      header: {
        cell: (cellProps: React.ThHTMLAttributes<HTMLElement> & {
          width?: number | string
          minWidth?: number
          colKey?: string
          widths: Record<string, number>
          setWidths: (next: Record<string, number>) => void
        }) => <ResizableHeaderCell {...cellProps} />,
      },
    }),
    [],
  )

  /** 勾选变化：更新状态 + 即刻持久化（数据量极小，无需防抖） */
  const onHiddenChange = useCallback(
    (next: string[]) => {
      setHiddenKeys(next)
      saveHiddenKeys(tableKey, userId, next)
    },
    [tableKey, userId],
  )
  const onHiddenReset = useCallback(() => {
    setHiddenKeys([])
    clearHiddenKeys(tableKey, userId)
  }, [tableKey, userId])

  const showSearch = search !== undefined
  const toolbar = showSearch || columns.some((column) => !(column.alwaysShow ?? true) || true) ? (
    <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 12 }}>
      {showSearch ? (
        <Input.Search
          allowClear
          placeholder={search?.placeholder}
          style={{ width: 240 }}
          value={keyword}
          onChange={(event) => {
            setKeyword(event.target.value)
            // 本地过滤页：清空即恢复全量（antd 的 allowClear 清除按钮不触发 onSearch）
            if (search?.localFields && !event.target.value) {
              setKeyword('')
            }
          }}
          onSearch={(value) => {
            setKeyword(value)
            search?.onKeyword?.(value.trim())
          }}
        />
      ) : (
        <span />
      )}
      <Space size={8}>
        <Segmented
          size="small"
          value={view}
          onChange={(value) => onViewChange(value as TableViewMode)}
          options={[
            { value: 'list', icon: <UnorderedListOutlined />, label: '列表' },
            { value: 'tile', icon: <AppstoreOutlined />, label: '平铺' },
          ]}
        />
        <Popover
          open={settingsOpen}
          onOpenChange={setSettingsOpen}
          trigger="click"
          placement="bottomRight"
          arrow={false}
          content={
            <ColumnSettingsPanel
              columns={columns}
              hiddenKeys={hiddenKeys}
              onChange={onHiddenChange}
              onReset={onHiddenReset}
            />
          }
        >
          <Tooltip title="列设置" placement="left">
            <Button aria-label="列设置" icon={<SettingOutlined />} />
          </Tooltip>
        </Popover>
      </Space>
    </div>
  ) : null

  if (view === 'tile') {
    return (
      <Fragment>
        {toolbar}
        <TileGrid rows={tileRows} columns={visibleColumns} rowKey={tableProps.rowKey} />
        {tableProps.pagination !== false && (
          <div style={{ display: 'flex', justifyContent: 'flex-end', marginTop: 12 }}>
            <Pagination
              current={serverPaged ? (paginationObject?.current ?? 1) : tilePage}
              pageSize={tilePageSize}
              total={serverPaged ? (paginationObject?.total ?? 0) : (searched ?? []).length}
              showSizeChanger={paginationObject?.showSizeChanger ?? false}
              showTotal={paginationObject?.showTotal}
              onChange={(page, size) => {
                setTilePage(page)
                if (serverPaged) {
                  paginationObject?.onChange?.(page, size)
                }
              }}
            />
          </div>
        )}
      </Fragment>
    )
  }

  return (
    <Fragment>
      {toolbar}
      <Table<T>
        {...tableProps}
        dataSource={searched}
        columns={columnsWithHeaderCell}
        components={components}
        scroll={scroll}
      />
    </Fragment>
  )
}
