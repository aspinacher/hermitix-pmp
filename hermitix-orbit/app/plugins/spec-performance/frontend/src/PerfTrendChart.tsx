import { useMemo } from 'react'
import { Empty, Typography } from 'antd'

/**
 * 极简 **SVG 折线图**（无第三方依赖）：坐标轴 + 网格 + 折线 + 端点标注。
 *
 * <p>`x` 是相对开始的**毫秒偏移**，`y` 是指标值。视图用 `viewBox` 缩放，宽度自适应容器——
 * 不引图表库（与仓库「能自绘就自绘」的一贯做法一致，见便签小地图 / 甘特图）。</p>
 */
export interface TrendPoint { x: number; y: number }

const W = 960

/** 毫秒偏移 → `m:ss`（趋势图横轴） */
export function offsetLabel(msValue: number): string {
  const totalSec = Math.max(0, Math.round(msValue / 1000))
  return `${Math.floor(totalSec / 60)}:${String(totalSec % 60).padStart(2, '0')}`
}

export default function PerfTrendChart({ title, unit, points, color, height = 180, formatY, xLabel }: {
  title: string
  unit?: string
  points: TrendPoint[]
  color: string
  height?: number
  formatY?: (value: number) => string
  /** 横轴刻度文案；缺省按「秒偏移 → m:ss」（同一次执行内的时序）。跨执行趋势传自己的（如日期） */
  xLabel?: (x: number) => string
}) {
  const padL = 58
  const padR = 16
  const padT = 12
  const padB = 24
  const innerW = W - padL - padR
  const innerH = height - padT - padB

  const chart = useMemo(() => {
    const data = points.filter((point) => Number.isFinite(point.x) && Number.isFinite(point.y))
    if (data.length === 0) {
      return null
    }
    const xMin = data[0].x
    const xMax = data[data.length - 1].x
    const yMaxRaw = Math.max(...data.map((point) => point.y))
    const yMax = yMaxRaw <= 0 ? 1 : yMaxRaw * 1.1
    const spanX = xMax - xMin || 1
    const px = (value: number) => padL + ((value - xMin) / spanX) * innerW
    const py = (value: number) => padT + innerH - (value / yMax) * innerH
    const line = data.map((point) => `${px(point.x).toFixed(1)},${py(point.y).toFixed(1)}`).join(' ')
    const grid = [0, 0.25, 0.5, 0.75, 1].map((ratio) => ({ y: padT + innerH - ratio * innerH, value: yMax * ratio }))
    const fmt = formatY ?? ((value: number) => value.toFixed(value >= 100 ? 0 : 1))
    return { data, px, py, line, grid, yMax, xMin, xMax, fmt }
  }, [points, innerW, innerH, padT, padL, formatY])

  return (
    <div>
      <Typography.Text strong style={{ fontSize: 13 }}>
        {title}{unit ? <Typography.Text type="secondary" style={{ fontSize: 12 }}>（{unit}）</Typography.Text> : null}
      </Typography.Text>
      {chart === null ? (
        <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="该时段没有数据" style={{ margin: '12px 0' }} />
      ) : (
        <svg viewBox={`0 0 ${W} ${height}`} preserveAspectRatio="none"
          style={{ width: '100%', height, border: '1px solid #f0f0f0', borderRadius: 6, background: '#fff' }}>
          {/* 网格 + Y 轴刻度 */}
          {chart.grid.map((row, index) => (
            <g key={index}>
              <line x1={padL} y1={row.y} x2={W - padR} y2={row.y} stroke="#f0f0f0" strokeWidth={1} />
              <text x={padL - 6} y={row.y + 3} textAnchor="end" fontSize={11} fill="#8c8c8c">{chart.fmt(row.value)}</text>
            </g>
          ))}
          {/* X 轴刻度：开始 / 中间 / 结束 */}
          {[chart.xMin, (chart.xMin + chart.xMax) / 2, chart.xMax].map((value, index) => (
            <text key={index} x={chart.px(value)} y={height - 8} fontSize={11} fill="#8c8c8c"
              textAnchor={index === 0 ? 'start' : index === 2 ? 'end' : 'middle'}>
              {(xLabel ?? offsetLabel)(value)}
            </text>
          ))}
          {/* 折线 */}
          <polyline points={chart.line} fill="none" stroke={color} strokeWidth={1.6}
            strokeLinejoin="round" strokeLinecap="round"
            vectorEffect="non-scaling-stroke" />
        </svg>
      )}
    </div>
  )
}
