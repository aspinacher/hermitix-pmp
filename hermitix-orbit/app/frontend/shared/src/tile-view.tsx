import type { ReactNode } from 'react'
import { Card, Typography } from 'antd'
import type { ColumnType, TableProps } from 'antd/es/table'
import { columnKey } from './table-storage'
import type { DataTableColumn } from './DataTable'

/**
 * 列表的**单元格取值**与**平铺卡片网格**（从 `DataTable` 拆出，控单文件长度）。
 *
 * <p>`valueOf / Dash` 同时被表格（空值兜底、排序、本地搜索）与平铺复用，故单独成模块；
 * 对 `DataTableColumn` 的引用是**仅类型**引用（编译期擦除，不产生运行期循环依赖）。</p>
 */

/** 空值占位：所有列表页统一的「—」 */
export function Dash() {
  return <Typography.Text type="secondary">—</Typography.Text>
}

/** 按 dataIndex 取嵌套值（antd 的 dataIndex 支持 `['a','b']`） */
export function valueOf<T>(row: T, dataIndex?: ColumnType<T>['dataIndex']): unknown {
  if (dataIndex === undefined || dataIndex === null) {
    return undefined
  }
  const segments = Array.isArray(dataIndex) ? dataIndex : [dataIndex]
  let value: unknown = row
  for (const segment of segments) {
    if (value === null || typeof value !== 'object') {
      return undefined
    }
    value = (value as Record<string, unknown>)[String(segment)]
  }
  return value
}

/** 单元格渲染：优先列自带 render；否则空值给「—」，其余转字符串（与表格一致）。 */
export function renderCell<T>(column: DataTableColumn<T>, row: T): ReactNode {
  const raw = valueOf(row, column.dataIndex)
  if (column.render) {
    return column.render(raw, row, 0) as ReactNode
  }
  if (raw === null || raw === undefined || raw === '') {
    return <Dash />
  }
  return String(raw)
}

/**
 * **平铺模式**的卡片网格（「列表页支持平铺模式」）。
 *
 * <p>零配置：**首列当卡片标题，其余可见列作「标签: 值」逐行铺开**——所以所有用共享
 * `DataTable` 的列表页自动获得平铺视图，无需逐页写卡片模板。列设置里隐藏的列不出现。</p>
 */
export function TileGrid<T>({ rows, columns, rowKey }: {
  rows: readonly T[]
  columns: DataTableColumn<T>[]
  rowKey?: TableProps<T>['rowKey']
}) {
  const [titleColumn, ...bodyColumns] = columns
  const keyOf = (row: T, index: number): string => {
    if (typeof rowKey === 'function') {
      return String(rowKey(row))
    }
    if (typeof rowKey === 'string') {
      return String((row as Record<string, unknown>)[rowKey] ?? index)
    }
    return String(index)
  }
  return (
    <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(260px, 1fr))', gap: 12 }}>
      {rows.map((row, index) => (
        <Card key={keyOf(row, index)} size="small" title={titleColumn ? renderCell(titleColumn, row) : null}>
          <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
            {bodyColumns.map((column) => (
              <div key={columnKey(column)} style={{ display: 'flex', gap: 8, alignItems: 'baseline' }}>
                <Typography.Text type="secondary" style={{ flex: '0 0 auto', minWidth: 76 }}>
                  {column.title as ReactNode}
                </Typography.Text>
                <div style={{ flex: 1, minWidth: 0, wordBreak: 'break-word' }}>{renderCell(column, row)}</div>
              </div>
            ))}
          </div>
        </Card>
      ))}
    </div>
  )
}
