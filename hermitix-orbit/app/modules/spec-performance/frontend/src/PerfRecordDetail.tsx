import { useCallback, useEffect, useMemo, useState } from 'react'
import {
  Alert, Button, Card, Checkbox, Col, Descriptions, Empty, Modal, Row, Select, Slider, Space, Statistic, Table, Tabs, Tag, Typography, message,
} from 'antd'
import { ArrowLeftOutlined, ReloadOutlined } from '@ant-design/icons'
import { GrafanaBoardCard, useGrafanaConfig, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import PerfTrendChart, { offsetLabel } from './PerfTrendChart'

/**
 * 性能测试 → **测试记录详情**（独立整页；路由 `/perf/records/:id`）。
 *
 * <p>数据来自执行节点回传的结果（`GET .../executions/{id}/report`）：概览指标 + 逐取样器统计 +
 * 错误记录。执行节点尚未回传时给出明确提示（而不是空表）。</p>
 */
interface Execution {
  id: number
  scenarioId?: number
  scenarioName?: string
  users?: number
  durationSec?: number
  status: string
  note?: string
  operator?: string
  startTime?: string
  endTime?: string
  createTime?: string
  /** 执行机（S-192）：领取它的节点 id + 名字快照（回传后认领行会删，故快照留在执行行上） */
  nodeId?: number
  nodeName?: string
}

/** 执行机（executor 插件 `GET /api/v1/nodes`）：拿它的当前状态/负载，补在名字旁边 */
interface ExecutorNode {
  id: number
  name?: string
  status?: string
  runningTasks?: number
  concurrency?: number
}

/** 本次执行的**设置快照**（S-192，`GET .../executions/{id}/settings`） */
interface ExecutionSettings {
  execution: {
    scenarioId?: number
    engine?: string
    runtime?: string
    delaySec?: number
    users?: number
    durationSec?: number
    status?: string
  }
  groups: {
    groupName?: string; users?: number; rampUpSec?: number; durationSec?: number
    mode?: string; loops?: number; delaySec?: number; onError?: string
  }[]
  parallel?: boolean
  onError?: string
}

interface Report {
  id: number
  status?: string
  startTime?: string
  endTime?: string
  durationMs?: number
  totalSamples?: number
  successSamples?: number
  failSamples?: number
  errorRate?: number
  avgRt?: number
  minRt?: number
  maxRt?: number
  medianRt?: number
  p90Rt?: number
  p95Rt?: number
  p99Rt?: number
  avgTps?: number
  maxTps?: number
  sentKb?: number
  receivedKb?: number
  updateTime?: string
}

interface Sampler {
  id: number
  label: string
  samples?: number
  failures?: number
  errorRate?: number
  avgRt?: number
  minRt?: number
  maxRt?: number
  medianRt?: number
  p95Rt?: number
  p99Rt?: number
  avgTps?: number
}

interface ReportError {
  id: number
  sampler?: string
  errorType?: string
  message?: string
  count?: number
  firstTime?: string
  lastTime?: string
}

/** 逐条失败样本（**报错日志**，S-193）：`t` 是相对开始的毫秒偏移 */
interface ReportLog {
  id: number
  t?: number
  sampler?: string
  level?: string
  message?: string
}

/** 时间序列里的一个桶（`t` 相对开始的毫秒偏移） */
interface SeriesPoint { t?: number; tps?: number; rt?: number; users?: number; errors?: number; bucketMs?: number }

interface ReportResponse {
  execution: Execution
  report: Report | null
  samplers: Sampler[]
  errors: ReportError[]
  series?: SeriesPoint[]
  logs?: ReportLog[]
}

const STATUS_COLOR: Record<string, string> = {
  PENDING: 'default', RUNNING: 'processing', DONE: 'green', FAILED: 'red', SUCCESS: 'green', STOPPED: 'orange',
}
const STATUS_LABEL: Record<string, string> = {
  PENDING: '待执行', RUNNING: '执行中', DONE: '已完成', FAILED: '失败', SUCCESS: '成功', STOPPED: '已停止',
}

/** 毫秒 → 展示串（保留一位小数，空值 —） */
const ms = (value?: number) => (value === undefined || value === null ? '—' : `${value.toFixed(1)}ms`)
/** 0~1 的失败率 → 成功率百分数 */
const successRate = (errorRate?: number) =>
  errorRate === undefined || errorRate === null ? '—' : `${((1 - errorRate) * 100).toFixed(2)}%`
const sampleRate = (failures?: number, samples?: number) =>
  !samples ? '—' : `${(((samples - (failures ?? 0)) / samples) * 100).toFixed(2)}%`

export default function PerfReportDetail({ http, navigate, params: routeParams }: PluginPageProps) {
  const executionId = Number(routeParams.id)
  /** Grafana 集成配置：未接时下面那几张图整块不显示，页面降级为自带的统计块（需求 10） */
  const grafana = useGrafanaConfig(http)
  const [data, setData] = useState<ReportResponse | null>(null)
  const [loading, setLoading] = useState(false)
  /** 该执行的场景是否配了 InfluxDB 结果输出（后端监听器逐样本写实时流） */
  const [liveSink, setLiveSink] = useState(false)
  /** 执行机（S-192）：名字快照来自执行行；状态/负载从 executor 节点表补（节点删了只剩快照名） */
  const [node, setNode] = useState<ExecutorNode | null>(null)
  /** 本次执行的**设置快照**（S-192）：「场景设置」页签用 */
  const [settings, setSettings] = useState<ExecutionSettings | null>(null)
  /** 趋势图筛选：显示哪些指标 / 重采样粒度（每 N 桶并一桶）/ 时段（百分比区间） */
  const [trendMetrics, setTrendMetrics] = useState<('tps' | 'rt' | 'users')[]>(['tps', 'rt', 'users'])
  const [trendGroup, setTrendGroup] = useState(1)
  const [trendRange, setTrendRange] = useState<[number, number]>([0, 100])

  const load = useCallback(async () => {
    if (!Number.isFinite(executionId)) {
      return
    }
    setLoading(true)
    try {
      const resp = await http.get<ReportResponse>(`/api/v1/executions/${executionId}/report`)
      setData(resp)
      // 执行机：名字来自执行行快照；状态从 executor 节点表补（节点已删则只剩快照名）
      const nodeId = resp?.execution?.nodeId
      if (nodeId) {
        const nodes = (await http.get<ExecutorNode[]>('/api/v1/nodes').catch(() => [])) ?? []
        setNode(nodes.find((item) => item.id === nodeId) ?? null)
      } else {
        setNode(null)
      }
      // 设置快照（拿不到就不显示这一页签，不影响其余）
      setSettings(await http.get<ExecutionSettings>(`/api/v1/executions/${executionId}/settings`)
        .catch(() => null))
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http, executionId])

  // 场景的「结果输出」配置：启用且数据源 = INFLUXDB 时，测试记录详情可以嵌**实时流**面板
  //（数据在 Grafana 的 InfluxDB 数据源里，执行进行中曲线就在长）；MYSQL/MQ 不适合面板直读。
  useEffect(() => {
    const scenarioId = data?.execution?.scenarioId
    if (!scenarioId) {
      setLiveSink(false)
      return
    }
    http.get<{ resultSink?: { enabled?: boolean; sinkType?: string; table?: string } }>(
      `/api/v1/scenarios/${scenarioId}/advanced`)
      .then((advanced) => {
        const sink = advanced?.resultSink
        setLiveSink(Boolean(sink?.enabled) && sink?.sinkType === 'INFLUXDB')
      })
      .catch(() => setLiveSink(false))
  }, [http, data?.execution?.scenarioId])

  useEffect(() => { void load() }, [load])

  const execution = data?.execution
  const report = data?.report ?? null
  const running = execution?.status === 'RUNNING' || execution?.status === 'PENDING'

  /** 趋势图数据：重采样（每 trendGroup 桶取均值 / 活跃线程取最大）→ 按时段百分比切片 */
  const trend = useMemo(() => {
    const series = data?.series ?? []
    if (series.length === 0) {
      return null
    }
    const avg = (values: number[]) => (values.length ? values.reduce((sum, value) => sum + value, 0) / values.length : 0)
    const grouped: { t: number; tps: number; rt: number; users: number }[] = []
    for (let i = 0; i < series.length; i += trendGroup) {
      const chunk = series.slice(i, i + trendGroup)
      grouped.push({
        t: chunk[0]?.t ?? 0,
        tps: avg(chunk.map((point) => point.tps ?? 0)),
        rt: avg(chunk.map((point) => point.rt ?? 0)),
        users: Math.max(...chunk.map((point) => point.users ?? 0)),
      })
    }
    const from = Math.floor((trendRange[0] / 100) * grouped.length)
    const to = Math.max(from + 1, Math.ceil((trendRange[1] / 100) * grouped.length))
    const sliced = grouped.slice(from, to)
    return {
      tps: sliced.map((point) => ({ x: point.t, y: point.tps })),
      rt: sliced.map((point) => ({ x: point.t, y: point.rt })),
      users: sliced.map((point) => ({ x: point.t, y: point.users })),
    }
  }, [data?.series, trendGroup, trendRange])

  // 执行进行中：整页 5s 自动刷新（实时流面板随 iframe 一起重载，曲线持续生长）；结束即停
  useEffect(() => {
    if (!running) {
      return
    }
    const timer = setInterval(() => void load(), 5000)
    return () => clearInterval(timer)
  }, [running, load])

  /** 报告弹窗：正式测试报告 / 调优报告都走它（生成 Markdown → 展示 → 下载 .md） */
  const [docOpen, setDocOpen] = useState(false)
  const [docTitle, setDocTitle] = useState('')
  const [docContent, setDocContent] = useState('')
  const [docBusy, setDocBusy] = useState(false)

  async function generateDoc(kind: string, title: string) {
    setDocBusy(true)
    try {
      const data = await http.post<{ content: string }>(`/api/v1/executions/${executionId}/${kind}`, {})
      setDocTitle(title)
      setDocContent(data?.content ?? '')
      setDocOpen(true)
    } catch (cause) {
      showError(cause)
    } finally {
      setDocBusy(false)
    }
  }

  function downloadDoc() {
    const url = URL.createObjectURL(new Blob([docContent], { type: 'text/markdown' }))
    const link = document.createElement('a')
    link.href = url
    link.download = `${docTitle}-执行${executionId}.md`
    link.click()
    URL.revokeObjectURL(url)
  }

  /** 缺陷复现步骤（H-8）：从执行数据自动生成 Markdown，复制走。 */
  async function openRepro() {
    setDocBusy(true)
    try {
      const data = await http.get<{ steps: string }>(`/api/v1/executions/${executionId}/repro-steps`)
      setDocTitle('缺陷复现步骤')
      setDocContent(data?.steps ?? '')
      setDocOpen(true)
    } catch (cause) {
      showError(cause)
    } finally {
      setDocBusy(false)
    }
  }

  function copyDoc() {
    void navigator.clipboard?.writeText(docContent).then(
      () => message.success('已复制'),
      () => message.warning('复制失败，请手动选择复制'),
    )
  }

  return (
    <Card
      loading={loading && !data}
      title={
        <Space size={8} wrap>
          <Button type="text" icon={<ArrowLeftOutlined />} onClick={() => navigate('/perf/records')}>返回</Button>
          <Typography.Text strong style={{ fontSize: 16 }}>
            {execution?.scenarioName || (execution ? `场景 #${execution.scenarioId}` : '测试记录')}
          </Typography.Text>
          {execution && <Tag color={STATUS_COLOR[execution.status]}>{STATUS_LABEL[execution.status] ?? execution.status}</Tag>}
        </Space>
      }
      extra={(
        <Space>
          <Button loading={docBusy} onClick={() => void openRepro()}>复现步骤</Button>
          <Button disabled={!report} loading={docBusy} onClick={() => void generateDoc('report-doc', '正式测试报告')}>正式报告</Button>
          <Button disabled={!report} loading={docBusy} onClick={() => void generateDoc('tuning-report', '调优报告')}>调优报告</Button>
          <Button icon={<ReloadOutlined />} onClick={() => void load()} loading={loading}>刷新</Button>
        </Space>
      )}
    >
      {!report ? (
        <Alert
          type="info"
          showIcon
          message="执行节点尚未回传压测结果"
          description="压测跑完后由执行节点调用 `POST /executions/{id}/report` 回传概览指标、逐取样器统计与错误记录，报告才会出现在这里。"
        />
      ) : (
        <Space orientation="vertical" size={16} style={{ display: 'flex' }}>
          {/* 概览指标（MeterSphere 的报告概览） */}
          <Row gutter={[16, 16]}>
            <Col span={4}><Statistic title="请求总数" value={report.totalSamples ?? 0} /></Col>
            <Col span={4}><Statistic title="成功率" value={successRate(report.errorRate)} /></Col>
            <Col span={4}><Statistic title="平均响应" value={ms(report.avgRt)} /></Col>
            <Col span={4}><Statistic title="最大响应" value={ms(report.maxRt)} /></Col>
            <Col span={4}><Statistic title="平均 TPS" value={report.avgTps?.toFixed(2) ?? '—'} /></Col>
            <Col span={4}><Statistic title="峰值 TPS" value={report.maxTps?.toFixed(2) ?? '—'} /></Col>
            <Col span={4}><Statistic title="P90" value={ms(report.p90Rt)} /></Col>
            <Col span={4}><Statistic title="P95" value={ms(report.p95Rt)} /></Col>
            <Col span={4}><Statistic title="P99" value={ms(report.p99Rt)} /></Col>
            <Col span={4}><Statistic title="失败请求" value={report.failSamples ?? 0} /></Col>
            <Col span={4}><Statistic title="发送" value={`${(report.sentKb ?? 0).toFixed(1)}KB`} /></Col>
            <Col span={4}><Statistic title="接收" value={`${(report.receivedKb ?? 0).toFixed(1)}KB`} /></Col>
          </Row>

          <Descriptions size="small" column={4} bordered>
            <Descriptions.Item label="开始时间">{report.startTime ?? '—'}</Descriptions.Item>
            <Descriptions.Item label="结束时间">{report.endTime ?? '—'}</Descriptions.Item>
            <Descriptions.Item label="耗时">{report.durationMs ? `${(report.durationMs / 1000).toFixed(1)}s` : '—'}</Descriptions.Item>
            <Descriptions.Item label="并发">{execution?.users ?? '—'}</Descriptions.Item>
            <Descriptions.Item label="执行人">{execution?.operator ?? '—'}</Descriptions.Item>
            <Descriptions.Item label="执行机">
              {execution?.nodeName
                ? <Space size={6}>
                    {execution.nodeName}
                    <Tag color={node && node.status === 'ONLINE' ? 'green' : 'default'}>
                      {node?.status ?? '（节点已移除）'}
                    </Tag>
                    {node?.runningTasks != null && node?.concurrency
                      ? <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                          负载 {node.runningTasks}/{node.concurrency}
                        </Typography.Text>
                      : null}
                  </Space>
                : (execution?.nodeId ? `#${execution.nodeId}` : '—（未领取 / 平台本机）')}
            </Descriptions.Item>
            <Descriptions.Item label="备注" span={2}>{execution?.note ?? '—'}</Descriptions.Item>
          </Descriptions>

          {/* 趋势图（**集成在页内**，不依赖 Grafana）：TPS / 响应时间 / 用户数，上方一排筛选微调 */}
          <Card size="small" title="趋势图" styles={{ body: { paddingTop: 12 } }}>
            <Space wrap size={16} style={{ marginBottom: 12 }}>
              <Checkbox.Group
                value={trendMetrics}
                onChange={(values) => setTrendMetrics(values as ('tps' | 'rt' | 'users')[])}
                options={[
                  { label: 'TPS', value: 'tps' }, { label: '响应时间', value: 'rt' }, { label: '用户数', value: 'users' },
                ]}
              />
              <Space size={6} align="center">
                <Typography.Text style={{ fontSize: 12 }}>粒度</Typography.Text>
                <Select size="small" style={{ width: 116 }} value={trendGroup}
                  onChange={(value) => setTrendGroup(value)}
                  options={[
                    { value: 1, label: '原始' }, { value: 2, label: '×2 合并' },
                    { value: 5, label: '×5 合并' }, { value: 10, label: '×10 合并' },
                  ]} />
              </Space>
              <Space size={6} align="center">
                <Typography.Text style={{ fontSize: 12 }}>时段</Typography.Text>
                <Slider range value={trendRange} style={{ width: 220, margin: 0 }}
                  onChange={(value) => setTrendRange(value as [number, number])}
                  tooltip={{ formatter: (value) => (value === undefined ? '' : `${value}%`) }} />
              </Space>
            </Space>
            {trend === null ? (
              <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="该次执行没有趋势数据" />
            ) : (
              <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
                {trendMetrics.includes('tps') && <PerfTrendChart title="TPS" unit="次/秒" points={trend.tps} color="#1677ff" />}
                {trendMetrics.includes('rt') && <PerfTrendChart title="响应时间" unit="ms" points={trend.rt} color="#52c41a" />}
                {trendMetrics.includes('users') && <PerfTrendChart title="用户数" unit="活跃线程" points={trend.users} color="#722ed1" />}
              </Space>
            )}
          </Card>

          {/* 实时流（InfluxDB + 后端监听器）：执行**进行中**就在长的曲线——跑时看实时、跑完看聚合。
              场景的结果输出启用且数据源 = InfluxDB 时才显示；RUNNING 时自动刷新（5s）让曲线持续生长。 */}
          {grafana && liveSink && (
            <GrafanaBoardCard
              config={grafana}
              note="该场景的「结果输出」未启用 InfluxDB，实时流面板无数据可画"
              panels={[
                { panel: 'liveTps', title: '实时流：TPS', height: 260 },
                { panel: 'liveRt', title: '实时流：响应时间', height: 260 },
                { panel: 'liveErrors', title: '实时流：错误样本', height: 260 },
              ]}
              vars={{ execution: executionId, measurement: 'perf_sample' }}
            />
          )}
          {running && (
            <Alert
              type="info"
              showIcon
              message="执行进行中"
              description={liveSink
                ? '上面的实时流面板每 5 秒自动刷新；执行结束后回传聚合报告（下面的统计与明细）。'
                : '执行结束后由执行节点回传聚合报告；要看执行中的实时曲线，请在场景「高级配置 › 结果输出」启用 InfluxDB。'}
              action={<Button size="small" icon={<ReloadOutlined />} onClick={() => void load()}>手动刷新</Button>}
            />
          )}

          {/* 指标图表：由 Grafana 呈现（需求 10）——本页只**嵌面板**，不自绘曲线；
              未接 Grafana 时整块不显示，页面降级为上面的统计块与下面的明细表。 */}
          {grafana && (
            <GrafanaBoardCard
              config={grafana}
              panels={[
                { panel: 'perfSamplers', title: '该次执行：响应时间分位', height: 280 },
                { panel: 'perfSummary', title: '该次执行：TPS 与错误率', height: 280 },
                ...(execution?.scenarioId
                  ? [{ panel: 'perfTrend', title: '该场景：历次执行趋势', height: 300 }]
                  : []),
              ]}
              vars={{
                execution: executionId,
                ...(execution?.scenarioId ? { scenario: execution.scenarioId } : {}),
              }}
            />
          )}

          <Tabs
            items={[
              {
                key: 'samplers',
                label: `聚合报告（${data?.samplers.length ?? 0}）`,
                children: (
                  <Table
                    rowKey="id"
                    size="small"
                    dataSource={data?.samplers ?? []}
                    pagination={false}
                    locale={{ emptyText: <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="没有取样器统计" /> }}
                    columns={[
                      { title: '请求', dataIndex: 'label' },
                      { title: '样本数', dataIndex: 'samples', width: 90, render: (v?: number) => v ?? '—' },
                      { title: '失败', dataIndex: 'failures', width: 80, render: (v?: number) => v ?? 0 },
                      {
                        title: '成功率', key: 'rate', width: 100,
                        render: (_: unknown, row: Sampler) => sampleRate(row.failures, row.samples),
                      },
                      { title: '平均', dataIndex: 'avgRt', width: 100, render: ms },
                      { title: '最小', dataIndex: 'minRt', width: 100, render: ms },
                      { title: '最大', dataIndex: 'maxRt', width: 100, render: ms },
                      { title: 'P90', dataIndex: 'p90Rt', width: 100, render: ms },
                      { title: 'P95', dataIndex: 'p95Rt', width: 100, render: ms },
                      { title: 'P99', dataIndex: 'p99Rt', width: 100, render: ms },
                      { title: 'TPS', dataIndex: 'avgTps', width: 90, render: (v?: number) => v?.toFixed(2) ?? '—' },
                    ]}
                  />
                ),
              },
              {
                key: 'errors',
                label: `错误记录（${data?.errors.length ?? 0}）`,
                children: (
                  <Table
                    rowKey="id"
                    size="small"
                    dataSource={data?.errors ?? []}
                    pagination={false}
                    locale={{ emptyText: <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="没有错误记录" /> }}
                    columns={[
                      { title: '请求', dataIndex: 'sampler', width: 200, render: (v?: string) => v || '—' },
                      { title: '错误类型', dataIndex: 'errorType', width: 200, render: (v?: string) => v || '—' },
                      { title: '次数', dataIndex: 'count', width: 90, render: (v?: number) => v ?? 0 },
                      { title: '错误信息', dataIndex: 'message', render: (v?: string) => v || '—' },
                      { title: '最后出现', dataIndex: 'lastTime', width: 170, render: (v?: string) => v || '—' },
                    ]}
                  />
                ),
              },
              {
                key: 'logs',
                label: `报错日志（${data?.logs?.length ?? 0}）`,
                children: (
                  <>
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      这次执行的**逐条失败样本**（不是聚合计数）——按发生顺序，「时间」是相对开始的偏移。
                      最多保留 1000 条；要按错误类型归并看「错误记录」页签。
                    </Typography.Text>
                    <Table
                      rowKey="id" size="small" style={{ marginTop: 8 }}
                      dataSource={data?.logs ?? []}
                      pagination={{ pageSize: 20, showSizeChanger: false, showTotal: (total) => `共 ${total} 条` }}
                      locale={{ emptyText: <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="没有逐条失败样本" /> }}
                      columns={[
                        { title: '时间', dataIndex: 't', width: 90, render: (v?: number) => offsetLabel(v ?? 0) },
                        { title: '取样器', dataIndex: 'sampler', width: 200, render: (v?: string) => v || '—' },
                        {
                          title: '级别', dataIndex: 'level', width: 80,
                          render: (v?: string) => <Tag color={v === 'ERROR' ? 'red' : 'orange'}>{v || 'ERROR'}</Tag>,
                        },
                        { title: '消息', dataIndex: 'message', render: (v?: string) => v || '—' },
                      ]}
                    />
                  </>
                ),
              },
              {
                key: 'settings',
                label: '场景设置',
                children: settings === null ? (
                  <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="没有设置快照" />
                ) : (
                  <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      这是**这次执行当时**的设置快照（不是场景当前值）——之后改了场景，回看这条记录仍是那时的设置。
                    </Typography.Text>
                    <Descriptions size="small" column={4} bordered>
                      <Descriptions.Item label="引擎">{settings.execution.engine || '—'}</Descriptions.Item>
                      <Descriptions.Item label="运行时">{settings.execution.runtime || '—'}</Descriptions.Item>
                      <Descriptions.Item label="延时启动">{settings.execution.delaySec ?? 0}s</Descriptions.Item>
                      <Descriptions.Item label="并发">{settings.execution.users ?? '—'}</Descriptions.Item>
                      <Descriptions.Item label="执行量">
                        {settings.execution.durationSec ? `${settings.execution.durationSec}s` : '—'}
                      </Descriptions.Item>
                      <Descriptions.Item label="压力组间">{settings.parallel ? '并行（待并发）' : '顺序'}</Descriptions.Item>
                      <Descriptions.Item label="出错处理" span={2}>
                        {settings.onError === 'STOP' ? '停止' : '继续'}
                      </Descriptions.Item>
                    </Descriptions>
                    {settings.groups.length === 0 ? (
                      <Typography.Text type="secondary">没有压力组明细（可能是早期记录）</Typography.Text>
                    ) : (
                      <Table
                        rowKey={(row, index) => `${row.groupName ?? 'g'}-${index ?? 0}`}
                        size="small"
                        dataSource={settings.groups}
                        pagination={false}
                        columns={[
                          { title: '压力组', dataIndex: 'groupName' },
                          { title: '并发用户', dataIndex: 'users', width: 100, align: 'right' as const },
                          { title: '加载(s)', dataIndex: 'rampUpSec', width: 90, align: 'right' as const },
                          { title: '持续(s)', dataIndex: 'durationSec', width: 90, align: 'right' as const },
                          { title: '迭代', dataIndex: 'loops', width: 90, align: 'right' as const, render: (v?: number) => v ?? '—' },
                          { title: '延时(s)', dataIndex: 'delaySec', width: 90, align: 'right' as const },
                          { title: '出错处理', dataIndex: 'onError', width: 110, render: (v?: string) => (v === 'STOP' ? '停止' : '继续') },
                        ]}
                      />
                    )}
                  </Space>
                ),
              },
            ]}
          />
        </Space>
      )}

      <Modal
        title={`${docTitle}（执行 #${executionId}）`}
        open={docOpen}
        onCancel={() => setDocOpen(false)}
        width={860}
        footer={(
          <Space>
            <Button onClick={() => setDocOpen(false)}>关闭</Button>
            <Button onClick={copyDoc}>复制</Button>
            <Button type="primary" onClick={downloadDoc}>下载 .md</Button>
          </Space>
        )}
      >
        <pre style={{ maxHeight: '60vh', overflow: 'auto', background: '#fafafa', padding: 12, borderRadius: 6, fontSize: 12 }}>
          {docContent}
        </pre>
      </Modal>
    </Card>
  )
}
