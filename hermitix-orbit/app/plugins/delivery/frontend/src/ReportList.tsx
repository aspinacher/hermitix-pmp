import { useCallback, useEffect, useState } from 'react'
import { Button, Card, Input, Popconfirm, Progress, Space, Tag, Typography, message } from 'antd'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PageData, PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 报告中心：执行结果聚合列表。
 *
 * <p>`GET /api/v1/reports`（分页 + 计划名 / 时间范围过滤）。报告由执行完成后聚合生成，
 * 因此这里是「跑过了什么、结果如何」的总入口。</p>
 */
export interface Report {
  id: number
  planId?: number
  planName?: string
  executionId?: string
  /** 执行状态：RUNNING / SUCCESS / FAILED / STOPPED 等 */
  status?: string
  total?: number
  passed?: number
  failed?: number
  skipped?: number
  /** 通过率（0~1 或 0~100，后端给什么就按 <=1 视作小数） */
  passRate?: number
  triggerType?: string
  startTime?: string
  endTime?: string
  durationMs?: number
  /** 归档标记（0/1，来自扩展表 `report_ext`）——列表 SQL 已带出，S-196 起有 UI */
  archived?: number
}

/** 把通过率归一化成百分数 */
export function toPercent(rate: number | undefined, passed?: number, total?: number): number | undefined {
  if (rate !== undefined) {
    return Math.round(rate <= 1 ? rate * 100 : rate)
  }
  if (passed !== undefined && total) {
    return Math.round((passed / total) * 100)
  }
  return undefined
}

/** 执行状态 → 标签颜色 */
export function statusTag(status?: string) {
  const map: Record<string, string> = {
    SUCCESS: 'green',
    PASSED: 'green',
    FAILED: 'red',
    RUNNING: 'blue',
    STOPPED: 'orange',
    SKIPPED: 'default',
  }
  return <Tag color={map[status ?? ''] ?? 'default'}>{status ?? '未知'}</Tag>
}

export default function ReportList({ http, navigate, user, hasPermission }: PluginPageProps) {
  const canManage = hasPermission('report:manage')
  // T-3 第五批：批量删除选中集（同前四批模式）
  const [selectedIds, setSelectedIds] = useState<number[]>([])
  const [rows, setRows] = useState<Report[]>([])
  const [total, setTotal] = useState(0)
  const [pageNum, setPageNum] = useState(1)
  const [pageSize, setPageSize] = useState(20)
  const [keyword, setKeyword] = useState('')
  const [loading, setLoading] = useState(false)

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const data = await http.get<PageData<Report>>('/api/v1/reports', {
        pageNum,
        pageSize,
        keyword: keyword || undefined,
      })
      setRows(data.list ?? [])
      setTotal(data.total ?? 0)
    } finally {
      setLoading(false)
    }
  }, [http, pageNum, pageSize, keyword])

  useEffect(() => {
    void load()
  }, [load])

  /**
   * **归档 / 取消归档**（S-196）：`POST /reports/{id}/archive`，body `{archived}`。
   * 此前 `ReportManage` 的归档与软删**都没有入口**（列表只给了「详情」）。
   */
  async function setArchived(report: Report, archived: boolean) {
    try {
      await http.post(`/api/v1/reports/${report.id}/archive`, { archived })
      message.success(archived ? '已归档' : '已取消归档')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** **删除（软删）**（S-196）：`DELETE /reports/{id}`，列表不再显示。 */
  async function remove(report: Report) {
    try {
      await http.del(`/api/v1/reports/${report.id}`)
      message.success('已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** T-3 批量删除：逐条删（无批量端点），allSettled 兜底——部分失败也如实报数 */
  async function batchRemove() {
    const results = await Promise.allSettled(selectedIds.map((id) => http.del(`/api/v1/reports/${id}`)))
    const ok = results.filter((r) => r.status === 'fulfilled').length
    const fail = results.length - ok
    message.success(`已删除 ${ok} 份报告${fail > 0 ? `，失败 ${fail} 份` : ''}`)
    setSelectedIds([])
    await load()
  }

  const columns: DataTableColumn<Report>[] = [
    {
      title: '报告',
      key: 'report',
      render: (_, report) => (
        <Space orientation="vertical" size={0}>
          <Space size={6}>
            <Typography.Text strong>{report.planName ?? `报告 #${report.id}`}</Typography.Text>
            {report.archived === 1 ? <Tag>已归档</Tag> : null}
          </Space>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            {report.executionId ?? `ID ${report.id}`}
          </Typography.Text>
        </Space>
      ),
    },
    {
      title: '状态',
      dataIndex: 'status', sortable: true,
      width: 110,
      render: (status?: string) => statusTag(status),
    },
    {
      title: '用例',
      key: 'cases',
      width: 200,
      render: (_, report) => (
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          共 {report.total ?? 0} · 通过 {report.passed ?? 0} · 失败 {report.failed ?? 0}
          {report.skipped ? ` · 跳过 ${report.skipped}` : ''}
        </Typography.Text>
      ),
    },
    {
      title: '通过率',
      key: 'passRate',
      width: 160,
      render: (_, report) => {
        const percent = toPercent(report.passRate, report.passed, report.total)
        return percent === undefined ? (
          '—'
        ) : (
          <Progress percent={percent} size="small" status={percent === 100 ? 'success' : 'normal'} />
        )
      },
    },
    { title: '触发方式', dataIndex: 'triggerType', sortable: true, width: 110, render: (value?: string) => value ?? '—' },
    { title: '开始时间', dataIndex: 'startTime', sortable: true, width: 180, render: (value?: string) => value ?? '—' },
    {
      title: '操作',
      key: 'actions',
      width: 210,
      render: (_, report) => (
        <Space size={2}>
          <Button type="link" onClick={() => navigate(`/reports/${report.id}`)}>详情</Button>
          {canManage && (
            <Button type="link" onClick={() => void setArchived(report, report.archived !== 1)}>
              {report.archived === 1 ? '取消归档' : '归档'}
            </Button>
          )}
          {canManage && (
            <Popconfirm title={`删除报告「${report.planName ?? report.id}」？`}
              onConfirm={() => void remove(report)}>
              <Button type="link" danger>删除</Button>
            </Popconfirm>
          )}
        </Space>
      ),
    },
  ]

  return (
    <Card
      title={<PageTitle text="报告中心" topic="report.list" />}
      extra={
        <Space size={8}>
          {canManage && selectedIds.length > 0 && (
            <Popconfirm title={`确认删除选中的 ${selectedIds.length} 份报告？`} onConfirm={() => void batchRemove()}>
              <Button danger>批量删除（{selectedIds.length}）</Button>
            </Popconfirm>
          )}
          <Input.Search
            placeholder="按计划名 / 执行号搜索"
            allowClear
            style={{ width: 260 }}
            onSearch={(value) => {
              setPageNum(1)
              setKeyword(value.trim())
            }}
          />
        </Space>
      }
    >
      <DataTable tableKey="report.list" user={user}
        rowKey="id"
        rowSelection={canManage ? { selectedRowKeys: selectedIds, onChange: (keys) => setSelectedIds(keys as number[]) } : undefined}
        columns={columns}
        dataSource={rows}
        loading={loading}
        pagination={{
          current: pageNum,
          pageSize,
          total,
          showSizeChanger: true,
          showTotal: (count) => `共 ${count} 条`,
          onChange: (page, size) => {
            setPageNum(page)
            setPageSize(size)
          },
        }}
      />
    </Card>
  )
}
