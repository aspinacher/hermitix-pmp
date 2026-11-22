import { useCallback, useEffect, useMemo, useState } from 'react'
import { Button, Card, Select, Space, Tag, Typography } from 'antd'
import dayjs from 'dayjs'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'

/**
 * RTM 追溯矩阵（LC-03，路由 rtm.view，设计册 §三）。
 *
 * <p>GET /api/v1/rtm（裸路径，运行时自动补项目前缀，S-230）：行 = 需求，
 * 列 = 用例/缺陷/里程碑/评审四个计数；用例数 = 0 的行即「覆盖缺口」，标红提示。
 * 导出走 GET /api/v1/rtm/export（RawBytes CSV），downloadRaw → Blob → a[download] 落地。</p>
 */

/** 矩阵行（rtm.matrix：需求主字段 + 四个计数列） */
interface RtmRow {
  id: number
  code: string
  title: string
  priority: string
  status: string
  caseCount: number
  defectCount: number
  milestoneCount: number
  reviewCount: number
}

const PRIORITY_COLOR: Record<string, string | undefined> = { P0: 'red', P1: 'orange', P2: 'blue', P3: undefined }
const STATUS_COLOR: Record<string, string | undefined> = { DRAFT: undefined, REVIEWED: 'blue', IMPLEMENTED: 'green', VERIFIED: 'green' }
const STATUS_OPTIONS = [
  { value: '', label: '全部状态' },
  { value: 'DRAFT', label: 'DRAFT' },
  { value: 'REVIEWED', label: 'REVIEWED' },
  { value: 'IMPLEMENTED', label: 'IMPLEMENTED' },
  { value: 'VERIFIED', label: 'VERIFIED' },
]
const COVERAGE_OPTIONS = [
  { value: 'all', label: '全部需求' },
  { value: 'gap', label: '有缺口（用例数 0）' },
]

export default function RtmView({ http, user }: PluginPageProps) {
  const [rows, setRows] = useState<RtmRow[]>([])
  const [loading, setLoading] = useState(false)
  const [statusFilter, setStatusFilter] = useState('')
  const [coverage, setCoverage] = useState('all')
  const [exporting, setExporting] = useState(false)

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<RtmRow[]>('/api/v1/rtm')) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  const filtered = useMemo(() => rows.filter((row) =>
    (statusFilter === '' || row.status === statusFilter) && (coverage !== 'gap' || row.caseCount === 0),
  ), [rows, statusFilter, coverage])

  const gapCount = useMemo(() => rows.filter((row) => row.caseCount === 0).length, [rows])

  async function exportCsv() {
    setExporting(true)
    try {
      const blob = await http.downloadRaw('/api/v1/rtm/export')
      const url = URL.createObjectURL(blob)
      const a = document.createElement('a')
      a.href = url
      a.download = `rtm-${dayjs().format('YYYYMMDD-HHmmss')}.csv`
      a.click()
      URL.revokeObjectURL(url)
    } catch (cause) {
      showError(cause)
    } finally {
      setExporting(false)
    }
  }

  const columns: DataTableColumn<RtmRow>[] = [
    { title: 'REQ 编号', dataIndex: 'code', sortable: true, width: 110 },
    { title: '标题', dataIndex: 'title', minWidth: 200 },
    {
      title: '优先级', dataIndex: 'priority', sortable: true, width: 90,
      render: (value: string) => <Tag color={PRIORITY_COLOR[value]}>{value}</Tag>,
    },
    {
      title: '状态', dataIndex: 'status', sortable: true, width: 120,
      render: (value: string) => <Tag color={STATUS_COLOR[value]}>{value}</Tag>,
    },
    {
      title: '用例数', dataIndex: 'caseCount', sortable: true, width: 120, align: 'right',
      render: (value: number) => value === 0
        ? <Typography.Text type="danger">{value}（缺口）</Typography.Text>
        : value,
    },
    { title: '缺陷数', dataIndex: 'defectCount', sortable: true, width: 90, align: 'right' },
    { title: '里程碑数', dataIndex: 'milestoneCount', sortable: true, width: 100, align: 'right' },
    { title: '评审数', dataIndex: 'reviewCount', sortable: true, width: 90, align: 'right' },
  ]

  return (
    <Card
      title={<PageTitle text="RTM 追溯矩阵" topic="rtm.view" />}
      extra={
        <Space wrap>
          <Select value={statusFilter} onChange={setStatusFilter} options={STATUS_OPTIONS} style={{ width: 150 }} />
          <Select value={coverage} onChange={setCoverage} options={COVERAGE_OPTIONS} style={{ width: 180 }} />
          <Button onClick={() => void exportCsv()} loading={exporting}>导出 RTM（CSV）</Button>
        </Space>
      }
    >
      {gapCount > 0 && (
        <Typography.Paragraph>
          <Typography.Text type="danger">
            {gapCount} 条需求没有关联任何用例——需求 → 用例链存在覆盖缺口，请到「需求列表」挂接用例。
          </Typography.Text>
        </Typography.Paragraph>
      )}
      <DataTable<RtmRow>
        tableKey="lifecycle.rtm"
        user={user}
        rowKey="id"
        columns={columns}
        dataSource={filtered}
        loading={loading}
        pagination={false}
      />
    </Card>
  )
}
