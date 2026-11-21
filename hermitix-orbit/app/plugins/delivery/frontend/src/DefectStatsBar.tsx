import { Space, Tag, Typography } from 'antd'

/** S-196①：`GET …/defects/statistics` 的响应形状（接口直连，无二次加工口径） */
export interface DefectStats {
  total: number
  byStatus: { status: string; count: number }[]
  bySeverity: { severity: string; count: number }[]
}

/**
 * **缺陷统计摘要条**（S-196①）：总数 / 按状态 / 按严重度。**纯展示件**——
 * 数据由页传入（`http` 是页级注入，组件不自行取数）；标签与配色复用页内同源
 * （`statusLabel` / `DEFECT_STATUS` / `SEVERITY_COLOR`），不做二次加工。独立成件（S-210 式）：
 * DefectList 已贴 500 行 ratchet，不再内联。
 */
export default function DefectStatsBar({ stats, statusLabel, statusColor, severityColor }: {
  stats: DefectStats | null
  statusLabel: (value?: string) => string | undefined
  statusColor: Record<string, string>
  severityColor: Record<string, string>
}) {
  if (!stats) return null
  return (
    <div style={{ marginBottom: 12 }}>
      <Space size={6} wrap>
        <Typography.Text strong>共 {stats.total} 条</Typography.Text>
        {stats.byStatus.map((item) => (
          <Tag key={item.status} color={statusColor[item.status] ?? 'default'}>
            {statusLabel(item.status) ?? item.status} {item.count}
          </Tag>
        ))}
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>｜</Typography.Text>
        {stats.bySeverity.map((item) => (
          <Tag key={item.severity} color={severityColor[item.severity] ?? 'default'}>
            {item.severity} {item.count}
          </Tag>
        ))}
      </Space>
    </div>
  )
}
