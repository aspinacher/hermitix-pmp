import { useCallback, useEffect, useMemo, useState } from 'react'
import { Alert, Card, Space, Tag, Typography } from 'antd'
import { DataTable, fetchAll } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn, PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * **通用块：实体列表**（`entity.list`）——S-232 P4。
 *
 * <p><b>「通用」的真意是抽象成「实体」</b>：配置只说「**哪个实体**、**哪些列**、**哪些筛选**」，
 * 不用写代码。这与「抽象成布局骨架」不同——布局骨架是空间结构，实体是**数据对象**，
 * 后者才真正可复用（22 个列表页的共性就是「一个实体的若干列」）。</p>
 *
 * <p><b>块拿什么数据</b>：一个**实体注册表**（见 {@link ../entities}）——
 * 「实体名 → 取数路径 + 默认列」。插件在清单里声明块时只给 {@code entity: 'artifact'}，
 * 由本块解析成实际的接口路径与列。</p>
 *
 * <p><b>为什么不是「配置直接写 SQL」</b>：SQL 要进后端（跨插件、方言、安全），
 * 而实体注册表是**宿主侧的一份声明**（插件提供实体，后端给取数路径）——
 * 配置侧只引用实体名，不碰数据访问。</p>
 */

/** 一列的定义（配置形态）。 */
export interface ColumnSpec {
  /** 列标题 */
  title: string
  /** 取值字段（dataIndex）；缺省用 {@link title} */
  field?: string
  /** 列宽（px） */
  width?: number
  /** 最小宽度（px）——窄容器下别把字压成竖排 */
  minWidth?: number
  /** 固定在右侧（操作列用） */
  fixed?: 'left' | 'right'
  /** 值类型：影响排序与对齐 */
  type?: 'text' | 'number' | 'tag' | 'boolean'
  /** tag 的颜色（type='tag' 时） */
  color?: string
  /** 不可隐藏（操作列） */
  alwaysShow?: boolean
}

/** 块在配置里的形态。 */
export interface EntityListSpec {
  /** 实体名（宿主实体注册表里的键） */
  entity: string
  /** 取数路径（相对当前作用域，如 `/api/v1/artifacts`）——由实体注册表补上 */
  path?: string
  /** 列定义 */
  columns: ColumnSpec[]
  /** 附加查询参数（筛选条件） */
  filters?: Record<string, string>
  /** 表格标题（缺省用实体名） */
  title?: string
  /** 是否显示搜索框（默认 true） */
  searchable?: boolean
}

/** 实体注册表的一项。 */
export interface EntityDef {
  /** 实体名 */
  name: string
  /** 取数路径（相对当前作用域，如 `/api/v1/artifacts`） */
  path: string
  /** 默认列 */
  columns: ColumnSpec[]
  /** 实体的人类可读名（表格标题用） */
  label?: string
}

export default function EntityListBlock({
  spec, http, user,
}: {
  spec: EntityListSpec
  http: PluginPageProps['http']
  user?: PluginPageProps['user']
}) {
  const [rows, setRows] = useState<Record<string, unknown>[]>([])
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<string | null>(null)

  const load = useCallback(async () => {
    setLoading(true)
    setError(null)
    try {
      const list = await fetchAll<Record<string, unknown>>(http, spec.path ?? '', spec.filters ?? {})
      setRows(list)
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : String(cause))
    } finally {
      setLoading(false)
    }
  }, [http, spec.path, spec.filters])

  useEffect(() => { void load() }, [load])

  const columns = useMemo<DataTableColumn<Record<string, unknown>>[]>(
    () => (spec.columns ?? []).map((column) => ({
      title: column.title,
      dataIndex: column.field ?? column.title,
      width: column.width,
      minWidth: column.minWidth,
      fixed: column.fixed,
      alwaysShow: column.alwaysShow,
      sortable: column.type === 'number' ? true : undefined,
      render: (value: unknown) => {
        if (column.type === 'tag') {
          return value ? <Tag color={column.color}>{String(value)}</Tag> : '—'
        }
        if (column.type === 'boolean') {
          return value ? '是' : '否'
        }
        return value === null || value === undefined || value === '' ? '—' : String(value)
      },
    })),
    [spec.columns],
  )

  if (error) {
    return <Alert type="error" showIcon message="取数失败" description={error} />
  }

  return (
    <Card size="small" title={spec.title} styles={{ body: { paddingTop: 12 } }}>
      <DataTable<Record<string, unknown>>
        tableKey={`block.${spec.entity}`}
        user={user as never}
        rowKey={(row) => String(row.id ?? row.key ?? Math.random())}
        size="small"
        loading={loading}
        dataSource={rows}
        columns={columns}
        search={spec.searchable === false
          ? undefined
          : { placeholder: '搜索', localFields: (spec.columns ?? []).map((c) => c.field ?? c.title) }}
        pagination={{ pageSize: 20, showSizeChanger: false, showTotal: (total) => `共 ${total} 条` }}
      />
      <Space style={{ marginTop: 8 }}>
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          实体「{spec.entity}」· {rows.length} 条
        </Typography.Text>
      </Space>
    </Card>
  )
}
