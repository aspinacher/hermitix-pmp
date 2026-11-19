import { useEffect, useMemo, useRef, useState } from 'react'
import { Card, Empty, Segmented, Table, Typography } from 'antd'

/**
 * **首页数据看板的轻量图表**（手写 SVG/div，不引图表库）——宿主与插件共用。
 *
 * <p>数据来自内核 `GET /api/v1/system/dashboard` 聚合的**报表小组件**（`{key, plugin, title, kind, data}`）；
 * 组件按 `kind` 渲染：`stat` → KPI 磁贴（{@link StatTiles}），`bar` → 条形，`line` → 折线，`table` → 表格。
 * 每块非 KPI 的小组件用 {@link ReportWidget} 包一张卡，右上角可在**图 / 表**间切换（可访问性：图表始终有表格等价物）。</p>
 *
 * <p>配色取「数据可视化」的一套**已验证分类色序**（按固定次序取用、不循环），文字一律用墨色令牌而非序列色。</p>
 */

/** 报表小组件（内核聚合接口的返回项）。 */
export interface DashboardWidget {
  key?: string
  plugin?: string
  title?: string
  kind?: string
  data?: WidgetRow[]
}

/** 一行数据：`stat`/`bar` 用 label+value；`line` 用 x+y(+series)；`table` 用任意列。 */
export interface WidgetRow {
  label?: unknown
  value?: unknown
  x?: unknown
  y?: unknown
  series?: unknown
  [key: string]: unknown
}

/** 分类色序（已按 CVD/对比度验证，固定次序取用，不循环）。 */
export const SERIES_COLORS = ['#2a78d6', '#eb6834', '#1baf7a', '#eda100', '#e87ba4', '#008300', '#4a3aa7', '#e34948']
const INK = { primary: '#0b0b0b', secondary: '#52514e', muted: '#898781', grid: '#e1e0d9', axis: '#c3c2b7' }

/** 数字格式化：整数带千分位，小数保留一位。 */
function fmt(value: unknown): string {
  const number = Number(value)
  if (value === null || value === undefined || Number.isNaN(number)) {
    return value === null || value === undefined ? '—' : String(value)
  }
  return Number.isInteger(number) ? number.toLocaleString('zh-CN') : number.toFixed(1)
}

/** 观察容器宽度（SVG 按实际像素绘制，文字不被拉伸）。 */
function useWidth() {
  const ref = useRef<HTMLDivElement>(null)
  const [width, setWidth] = useState(0)
  useEffect(() => {
    const element = ref.current
    if (!element) {
      return
    }
    const observer = new ResizeObserver((entries) => {
      for (const entry of entries) {
        setWidth(entry.contentRect.width)
      }
    })
    observer.observe(element)
    return () => observer.disconnect()
  }, [])
  return [ref, width] as const
}

/** 一组 KPI 磁贴（`stat`）：大数字 + 标签。 */
export function StatTiles({ items }: { items: { label: string; value: unknown }[] }) {
  return (
    <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(148px, 1fr))', gap: 12 }}>
      {items.map((item, index) => (
        <div key={`${item.label}-${index}`} style={{ border: '1px solid rgba(11,11,11,0.10)', borderRadius: 8, padding: '12px 14px' }}>
          <div style={{ fontSize: 12, color: INK.secondary, marginBottom: 2 }}>{item.label}</div>
          <div style={{ fontSize: 26, fontWeight: 600, color: INK.primary, lineHeight: 1.2 }}>{fmt(item.value)}</div>
        </div>
      ))}
    </div>
  )
}

/** 横向条形（`bar`）：单度量、单一色相；标签在左、数值在右。 */
export function BarChart({ data }: { data: { label: string; value: unknown }[] }) {
  const max = Math.max(1, ...data.map((row) => Number(row.value) || 0))
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
      {data.map((row, index) => {
        const pct = ((Number(row.value) || 0) / max) * 100
        return (
          <div key={`${row.label}-${index}`} style={{ display: 'grid', gridTemplateColumns: '120px 1fr 64px', alignItems: 'center', gap: 8 }}>
            <span style={{ fontSize: 12, color: INK.secondary, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }} title={row.label}>{row.label}</span>
            <span style={{ height: 14, background: 'rgba(11,11,11,0.05)', borderRadius: 4 }}>
              <span style={{ display: 'block', width: `${pct}%`, height: '100%', background: SERIES_COLORS[0], borderRadius: 4 }} />
            </span>
            <span style={{ fontSize: 12, color: INK.primary, textAlign: 'right', fontVariantNumeric: 'tabular-nums' }}>{fmt(row.value)}</span>
          </div>
        )
      })}
    </div>
  )
}

/** 折线（`line`）：单 / 多序列，x 轴按出现顺序去重，y 轴 0~上取整；≥2 序列带图例，悬停出十字线 + 提示。 */
export function LineChart({ data, height = 220 }: { data: WidgetRow[]; height?: number }) {
  const [ref, width] = useWidth()
  const [hover, setHover] = useState<number | null>(null)

  const model = useMemo(() => {
    const xs: string[] = []
    const seriesNames: string[] = []
    const points = new Map<string, Map<string, number>>()   // series → x → y
    for (const row of data) {
      const x = String(row.x ?? '')
      const name = row.series === null || row.series === undefined ? '' : String(row.series)
      const y = Number(row.y)
      if (!xs.includes(x)) {
        xs.push(x)
      }
      if (!seriesNames.includes(name)) {
        seriesNames.push(name)
      }
      if (!points.has(name)) {
        points.set(name, new Map())
      }
      points.get(name)!.set(x, Number.isNaN(y) ? 0 : y)
    }
    let max = 0
    for (const map of points.values()) {
      for (const value of map.values()) {
        max = Math.max(max, value)
      }
    }
    return { xs, seriesNames, points, max: max <= 0 ? 1 : max }
  }, [data])

  const pad = { left: 48, right: 16, top: 12, bottom: 26 }
  const plotW = Math.max(0, width - pad.left - pad.right)
  const plotH = Math.max(0, height - pad.top - pad.bottom)
  const stepX = model.xs.length > 1 ? plotW / (model.xs.length - 1) : 0
  const xAt = (index: number) => pad.left + (model.xs.length > 1 ? index * stepX : plotW / 2)
  const yAt = (value: number) => pad.top + plotH - (value / model.max) * plotH
  const ticks = [0, 0.25, 0.5, 0.75, 1].map((fraction) => model.max * fraction)

  if (model.xs.length === 0) {
    return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无数据" />
  }

  return (
    <div>
      <div ref={ref} style={{ position: 'relative', width: '100%' }}>
        {width > 0 && (
          <svg width={width} height={height} role="img">
            {ticks.map((tick, index) => (
              <g key={index}>
                <line x1={pad.left} x2={width - pad.right} y1={yAt(tick)} y2={yAt(tick)} stroke={INK.grid} strokeWidth={1} />
                <text x={pad.left - 8} y={yAt(tick) + 4} textAnchor="end" fontSize={11} fill={INK.muted} style={{ fontVariantNumeric: 'tabular-nums' }}>{fmt(Math.round(tick))}</text>
              </g>
            ))}
            {/* x 轴刻度：点多时抽稀，避免标签打架 */}
            {model.xs.map((label, index) => {
              const every = Math.ceil(model.xs.length / 8)
              if (index % every !== 0 && index !== model.xs.length - 1) {
                return null
              }
              return (
                <text key={label} x={xAt(index)} y={height - 8} textAnchor="middle" fontSize={11} fill={INK.muted}>{String(label).slice(5)}</text>
              )
            })}
            {model.seriesNames.map((name, seriesIndex) => {
              const map = model.points.get(name)!
              const path = model.xs.map((x, index) => `${index === 0 ? 'M' : 'L'}${xAt(index)},${yAt(map.get(x) ?? 0)}`).join(' ')
              const color = SERIES_COLORS[seriesIndex % SERIES_COLORS.length]
              return (
                <g key={name}>
                  <path d={path} fill="none" stroke={color} strokeWidth={2} />
                  {model.xs.map((x, index) => (
                    <circle key={x} cx={xAt(index)} cy={yAt(map.get(x) ?? 0)} r={4} fill={color} stroke="#fff" strokeWidth={1} />
                  ))}
                </g>
              )
            })}
            {hover !== null && (
              <line x1={xAt(hover)} x2={xAt(hover)} y1={pad.top} y2={pad.top + plotH} stroke={INK.axis} strokeWidth={1} strokeDasharray="4 4" />
            )}
            {/* 悬停命中区：整列 */}
            {model.xs.map((label, index) => (
              <rect key={label} x={xAt(index) - stepX / 2} y={pad.top} width={stepX || plotW} height={plotH}
                fill="transparent" onMouseEnter={() => setHover(index)} onMouseLeave={() => setHover(null)} />
            ))}
          </svg>
        )}
        {hover !== null && (
          <div style={{
            position: 'absolute', left: Math.min(xAt(hover) + 8, Math.max(0, width - 168)), top: 8,
            background: '#fff', border: '1px solid rgba(11,11,11,0.10)', borderRadius: 6, padding: '6px 10px',
            fontSize: 12, boxShadow: '0 2px 8px rgba(0,0,0,0.12)', pointerEvents: 'none',
          }}>
            <div style={{ color: INK.secondary, marginBottom: 2 }}>{model.xs[hover]}</div>
            {model.seriesNames.map((name, seriesIndex) => (
              <div key={name} style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                <span style={{ width: 8, height: 8, borderRadius: 2, background: SERIES_COLORS[seriesIndex % SERIES_COLORS.length] }} />
                {name && <span style={{ color: INK.secondary }}>{name}</span>}
                <span style={{ marginLeft: 'auto', color: INK.primary, fontVariantNumeric: 'tabular-nums' }}>{fmt(model.points.get(name)!.get(model.xs[hover]))}</span>
              </div>
            ))}
          </div>
        )}
      </div>
      {model.seriesNames.length >= 2 && (
        <div style={{ display: 'flex', gap: 16, justifyContent: 'center', marginTop: 4 }}>
          {model.seriesNames.map((name, seriesIndex) => (
            <span key={name} style={{ display: 'flex', alignItems: 'center', gap: 6, fontSize: 12, color: INK.secondary }}>
              <span style={{ width: 8, height: 8, borderRadius: 2, background: SERIES_COLORS[seriesIndex % SERIES_COLORS.length] }} />
              {name}
            </span>
          ))}
        </div>
      )}
    </div>
  )
}

/** 表格（`table`）：列名取首行键。 */
export function RowsTable({ rows }: { rows: WidgetRow[] }) {
  if (rows.length === 0) {
    return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无数据" />
  }
  const columns = Object.keys(rows[0]).map((key) => ({
    title: key, dataIndex: key, key,
    render: (value: unknown) => <span style={{ fontVariantNumeric: 'tabular-nums' }}>{value === null || value === undefined ? '—' : String(value)}</span>,
  }))
  return <Table size="small" rowKey={(_, index) => String(index)} columns={columns} dataSource={rows} pagination={false} scroll={{ x: true }} />
}

/** 一块小组件卡片：按 `kind` 渲染图表，右上角可切「图 / 表」。 */
export function ReportWidget({ widget }: { widget: DashboardWidget }) {
  const [mode, setMode] = useState<'chart' | 'table'>('chart')
  const rows = widget.data ?? []
  const kind = widget.kind ?? 'table'
  const numeric = rows.map((row) => ({ label: String(row.label ?? ''), value: row.value }))

  return (
    <Card
      size="small"
      title={widget.title}
      extra={<Segmented size="small" value={mode} onChange={(value) => setMode(value as 'chart' | 'table')} options={[{ label: '图', value: 'chart' }, { label: '表', value: 'table' }]} />}
    >
      {mode === 'table' ? (
        <RowsTable rows={rows} />
      ) : kind === 'bar' ? (
        <BarChart data={numeric} />
      ) : kind === 'line' ? (
        <LineChart data={rows} />
      ) : (
        <RowsTable rows={rows} />
      )}
    </Card>
  )
}

/** 整块「数据看板」：把 `stat` 类聚成一行 KPI 磁贴，其余逐块成卡。 */
export function DashboardReports({ widgets }: { widgets: DashboardWidget[] }) {
  if (widgets.length === 0) {
    return (
      <Card size="small" title="数据看板">
        <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={<Typography.Text type="secondary">暂无报表数据</Typography.Text>} />
      </Card>
    )
  }
  const stats = widgets.filter((widget) => widget.kind === 'stat')
  const others = widgets.filter((widget) => widget.kind !== 'stat')
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      {stats.length > 0 && (
        <Card size="small" title="平台概览">
          <StatTiles items={stats.flatMap((widget) => (widget.data ?? []).map((row) => ({ label: String(row.label ?? ''), value: row.value })))} />
        </Card>
      )}
      {others.map((widget, index) => (
        <ReportWidget key={widget.key ?? index} widget={widget} />
      ))}
    </div>
  )
}
