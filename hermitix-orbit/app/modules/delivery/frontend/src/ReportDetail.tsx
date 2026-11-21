import { useEffect, useState } from 'react'
import { Alert, Button, Card, Descriptions, Progress, Space, Table, Tag, Typography } from 'antd'
import type { ColumnsType } from 'antd/es/table'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { statusTag, toPercent, type Report } from './ReportList'

/**
 * 报告详情。
 *
 * <p>`GET /api/v1/reports/{id}`：先看汇总（通过率、耗时、触发方式），再看逐条用例结果。
 * 失败的用例给出错误摘要，便于直接定位。</p>
 */
interface CaseResult {
  caseId?: number
  caseName?: string
  status?: string
  durationMs?: number
  message?: string
}

interface ReportDetail extends Report {
  caseResults?: CaseResult[]
  envVars?: Record<string, string>
}

export default function ReportDetail({ http, params, navigate }: PluginPageProps) {
  const id = params.id
  const [report, setReport] = useState<ReportDetail | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [loading, setLoading] = useState(true)

  useEffect(() => {
    if (!id) {
      setError('缺少报告 ID')
      setLoading(false)
      return
    }
    setLoading(true)
    http
      .get<ReportDetail>(`/api/v1/reports/${id}`)
      .then(setReport)
      .catch((cause: Error) => setError(cause.message))
      .finally(() => setLoading(false))
  }, [http, id])

  if (error) {
    return (
      <Alert
        type="error"
        showIcon
        message="读取报告失败"
        description={error}
        action={
          <Button size="small" onClick={() => navigate('/reports')}>
            返回列表
          </Button>
        }
      />
    )
  }

  const percent = report ? toPercent(report.passRate, report.passed, report.total) : undefined

  const columns: ColumnsType<CaseResult> = [
    {
      title: '用例',
      dataIndex: 'caseName',
      render: (name: string | undefined, row: CaseResult) => name ?? `用例 #${row.caseId ?? '—'}`,
    },
    { title: '结果', dataIndex: 'status', width: 120, render: (status?: string) => statusTag(status) },
    {
      title: '耗时',
      dataIndex: 'durationMs',
      width: 110,
      render: (value?: number) => (value === undefined ? '—' : `${value} ms`),
    },
    {
      title: '说明',
      dataIndex: 'message',
      render: (message?: string) => (message ? <Typography.Text type="danger">{message}</Typography.Text> : '—'),
    },
  ]

  return (
    <Space orientation="vertical" size={16} style={{ display: 'flex' }}>
      <Card
        title={report ? report.planName ?? `报告 #${report.id}` : '报告详情'}
        loading={loading}
        extra={
          <Button onClick={() => navigate('/reports')}>返回列表</Button>
        }
      >
        {report && (
          <>
            <Descriptions
              column={2}
              items={[
                { key: 'status', label: '状态', children: statusTag(report.status) },
                { key: 'trigger', label: '触发方式', children: report.triggerType ?? '—' },
                { key: 'start', label: '开始时间', children: report.startTime ?? '—' },
                { key: 'end', label: '结束时间', children: report.endTime ?? '—' },
                {
                  key: 'duration',
                  label: '耗时',
                  children: report.durationMs === undefined ? '—' : `${(report.durationMs / 1000).toFixed(1)} 秒`,
                },
                {
                  key: 'cases',
                  label: '用例统计',
                  children: (
                    <Space size={4} wrap>
                      <Tag>共 {report.total ?? 0}</Tag>
                      <Tag color="green">通过 {report.passed ?? 0}</Tag>
                      <Tag color="red">失败 {report.failed ?? 0}</Tag>
                      {report.skipped ? <Tag>跳过 {report.skipped}</Tag> : null}
                    </Space>
                  ),
                },
              ]}
            />
            {percent !== undefined && (
              <div style={{ marginTop: 16 }}>
                <Typography.Text type="secondary">通过率</Typography.Text>
                <Progress percent={percent} status={percent === 100 ? 'success' : 'normal'} />
              </div>
            )}
          </>
        )}
      </Card>

      <Card title="用例结果">
        <Table
          rowKey={(row) => String(row.caseId ?? row.caseName)}
          columns={columns}
          dataSource={report?.caseResults ?? []}
          loading={loading}
          pagination={false}
          locale={{ emptyText: '暂无逐条结果' }}
        />
      </Card>
    </Space>
  )
}
