import { useCallback, useEffect, useMemo, useState } from 'react'
import {
  Alert, Button, Card, DatePicker, Dropdown, Empty, Modal, Popconfirm, Segmented, Select, Space, Table, Tag, Tooltip, Typography, message,
} from 'antd'
import { DownOutlined, ReloadOutlined } from '@ant-design/icons'
import { DataTable, GrafanaBoardCard, PageTitle, useGrafanaConfig, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import PerfTrendChart from './PerfTrendChart'

/**
 * 性能测试 → **测试记录**（`/perf/records`）：每一次压测执行的记录与结果，点进去看指标详情。
 *
 * <p>布局**参考 Grafana**（用户 2026-11-04）：一条页面上「**筛选条 → 趋势区 → 记录表**」从上到下，
 * 趋势是主视觉、表是明细。此前把「列表 / 图表」拆成两个页签，两套筛选各来一遍（同一件事选两遍），
 * 且**图表页的趋势只走 Grafana**——没接数据看板就整块不可用，于是「最基础的 TPS / 响应时间趋势图都没有」。
 * 现在：**趋势默认内建**（用记录本身带的 avgTps / avgRt / 成功率 / 并发，不需要任何外部依赖），
 * 接了 Grafana 再可切到它的面板——两法并存（用户 2026-11-04 明确要求）。</p>
 *
 * <p>这里有两件容易混的事，界面刻意分开：**状态**是压测跑出来的（成功 / 失败 / 执行中…），
 * **结论**是**人**下的判断（待定 / 通过 / 不通过 / 忽略）。结论在行内下拉里设置。</p>
 *
 * <p>数据来自 `GET /api/v1/executions`（最近 100 条，一次性全量——因此搜索与筛选都是 {@link DataTable}
 * 的**本地过滤**）。<b>S-154</b>：记录**归属编排**（`planRunId` / `planName`）。</p>
 */
interface Execution {
  id: number
  scenarioId?: number
  scenarioName?: string
  /** 归属的**编排运行**（S-154）：直接执行脚本（无编排）时为空 */
  planRunId?: number
  /** 归属**编排**的名称 */
  planName?: string
  users?: number
  durationSec?: number
  status: string
  note?: string
  operator?: string
  startTime?: string
  endTime?: string
  createTime?: string
  /** 回传过结果时非空（左右连接 perf_report） */
  reportId?: number
  totalSamples?: number
  errorRate?: number
  avgRt?: number
  avgTps?: number
  /** 人下的结论（缺省即「待定」）与结论备注 */
  conclusion?: string
  conclusionNote?: string
  /** 执行机领取后的实时进度（0~100） */
  progressPct?: number
  progressJson?: string
  /** 领取它的执行机节点 id 与时间 */
  nodeId?: number
  /** 执行机名字快照（S-192；认领行回传即删，故快照留在执行行上） */
  nodeName?: string
  claimedTime?: string
  iterationId?: number
  iterationName?: string
}

const STATUS_COLOR: Record<string, string> = {
  PENDING: 'default', RUNNING: 'processing', DONE: 'green', FAILED: 'red', SUCCESS: 'green', STOPPED: 'orange',
}
const STATUS_LABEL: Record<string, string> = {
  PENDING: '待执行', RUNNING: '执行中', DONE: '已完成', FAILED: '失败', SUCCESS: '成功', STOPPED: '已停止',
}

/** 测试记录**名称**：自动生成、见名知意——「场景名 · 并发 · 执行量」。 */
function recordName(row: Pick<Execution, 'scenarioId' | 'scenarioName' | 'users' | 'durationSec'>): string {
  const parts = [row.scenarioName || `场景 #${row.scenarioId ?? '?'}`]
  if (row.users) {
    parts.push(`${row.users}线程`)
  }
  if (row.durationSec) {
    parts.push(`${row.durationSec}秒`)
  }
  return parts.join(' · ')
}

/** 结论选项：人给的判断，与压测状态无关 */
const CONCLUSION_OPTIONS = [
  { value: 'PENDING', label: '待定' },
  { value: 'PASS', label: '通过' },
  { value: 'FAIL', label: '不通过' },
  { value: 'IGNORED', label: '忽略' },
]

/** 进行中执行的进度行：细进度条 + 最近一拍快照（活跃线程/TPS/错误数） */
function ProgressLine({ pct, snapshot }: { pct: number; snapshot?: string }) {
  let extra = ''
  try {
    const parsed = snapshot ? (JSON.parse(snapshot) as Record<string, unknown>) : undefined
    if (parsed) {
      const tps = Number(parsed.tps ?? 0)
      const threads = Number(parsed.activeThreads ?? 0)
      const errors = Number(parsed.errorCount ?? 0)
      extra = `线程 ${threads} · TPS ${tps}${errors > 0 ? ` · 错误 ${errors}` : ''}`
    }
  } catch {
    /* 快照解析不了就不显示附加行 */
  }
  return (
    <Space orientation="vertical" size={0} style={{ width: 120 }}>
      <Typography.Text type="secondary" style={{ fontSize: 12 }}>{pct}%</Typography.Text>
      <div style={{ height: 4, background: '#f0f0f0', borderRadius: 2 }}>
        <div style={{ width: `${Math.min(100, Math.max(0, pct))}%`, height: 4, background: '#1677ff', borderRadius: 2 }} />
      </div>
      {extra && <Typography.Text type="secondary" style={{ fontSize: 12 }}>{extra}</Typography.Text>}
    </Space>
  )
}

/** 跨执行趋势的横轴标签：`MM-DD HH:mm`（无时间回退 id） */
function runTimeLabel(row: Execution): string {
  const raw = row.startTime ?? row.createTime
  return raw ? raw.slice(5, 16) : `#${row.id}`
}

export default function PerfRecords({ http, hasPermission, navigate, user }: PluginPageProps) {
  const [rows, setRows] = useState<Execution[]>([])
  const [loading, setLoading] = useState(false)
  /** 勾选的行：用于「生成」 */
  const [selectedIds, setSelectedIds] = useState<number[]>([])
  /** 单一筛选条：编排 / 场景 / 状态 / 结论 / 执行时间 */
  const [listPlan, setListPlan] = useState<string>('all')
  const [listScenario, setListScenario] = useState<'all' | number>('all')
  const [listStatus, setListStatus] = useState<string>('all')
  const [listConclusion, setListConclusion] = useState<string>('all')
  const [listRange, setListRange] = useState<[string, string] | null>(null)
  /** 项目迭代（S-194：`/iterations` 只有接口没有 UI）——迭代筛选 + 「归入迭代」用 */
  const [iterations, setIterations] = useState<{ id: number; name: string; status?: string }[]>([])
  const [listIteration, setListIteration] = useState<'all' | number>('all')
  const [iterOpen, setIterOpen] = useState(false)
  const [iterValue, setIterValue] = useState<number | 'none' | undefined>(undefined)
  const [iterSaving, setIterSaving] = useState(false)
  /** 「自动结论」进行中（S-194） */
  const [autoBusy, setAutoBusy] = useState(false)
  /** 「生成正式报告」进行中（逐条调后端 report-doc） */
  const [genBusy, setGenBusy] = useState(false)
  /** 趋势呈现方式：**内建**（默认，不依赖外部） / **Grafana**（接了数据看板才可切） */
  const [trendMode, setTrendMode] = useState<'builtin' | 'grafana'>('builtin')
  const grafana = useGrafanaConfig(http)

  const canManage = hasPermission('scenario:manage')

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<Execution[]>('/api/v1/executions')) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  // 项目迭代清单（内核表 `sys_project_iteration`，插件只读）——迭代筛选与归属用（S-194）
  useEffect(() => {
    void (async () => {
      setIterations((await http.get<{ id: number; name: string; status?: string }[]>(
        '/api/v1/iterations').catch(() => [])) ?? [])
    })()
  }, [http])

  // 有进行中的执行时每 5s 自动刷新——进度是执行机周期上报的，页面不刷就停在最后一拍
  useEffect(() => {
    if (!rows.some((row) => row.status === 'PENDING' || row.status === 'RUNNING')) {
      return
    }
    const timer = setInterval(() => { void load() }, 5000)
    return () => clearInterval(timer)
  }, [rows, load])

  /** 停止一次进行中的压测（已结束的会被服务端拒绝） */
  async function stopExecution(row: Execution) {
    try {
      await http.post(`/api/v1/executions/${row.id}/stop`, {})
      message.success(`已停止执行 #${row.id}`)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 设置结论：行内下拉即时落库 */
  async function saveConclusion(executionIds: number[], state: string, note?: string) {
    try {
      await http.post('/api/v1/executions/conclusion', { executionIds, state, note })
      message.success('结论已更新')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** **归入迭代**（S-194）：把勾选的记录批量归到某项目迭代；选「清除归属」则解绑。 */
  async function assignIteration() {
    if (selectedIds.length === 0) {
      return
    }
    setIterSaving(true)
    try {
      await http.post('/api/v1/executions/iteration', {
        executionIds: selectedIds,
        iterationId: iterValue === 'none' || iterValue === undefined ? null : iterValue,
      })
      message.success(iterValue === 'none' ? '已清除迭代归属' : '已归入迭代')
      setIterOpen(false)
      setIterValue(undefined)
      setSelectedIds([])
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setIterSaving(false)
    }
  }

  /**
   * **自动结论**（S-194）：按错误率阈值**批量判定**——≤ 阈值 PASS、> 阈值 FAIL、无报告/零样本 PENDING。
   * 阈值走基础配置 `perf.conclusion.max-error-rate`（默认 1%）。结论平时是人的判断，这是「一键生成」。
   */
  async function autoConclusion() {
    if (selectedIds.length === 0) {
      return
    }
    setAutoBusy(true)
    try {
      await http.post('/api/v1/executions/conclusion/auto', { executionIds: selectedIds })
      message.success(`已按阈值自动判定 ${selectedIds.length} 条结论`)
      setSelectedIds([])
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setAutoBusy(false)
    }
  }

  /** 导出该次运行的**脚本 + 配置**压缩包（后端给 Base64，这里解成 Blob 触发下载） */
  async function exportExecution(row: Execution) {
    try {
      const data = await http.get<{ filename?: string; content: string }>(`/api/v1/executions/${row.id}/export`)
      const binary = atob(data?.content ?? '')
      const bytes = new Uint8Array(binary.length)
      for (let index = 0; index < binary.length; index += 1) {
        bytes[index] = binary.charCodeAt(index)
      }
      const url = URL.createObjectURL(new Blob([bytes]))
      const link = document.createElement('a')
      link.href = url
      link.download = data?.filename ?? `execution-${row.id}.zip`
      link.click()
      URL.revokeObjectURL(url)
    } catch (cause) {
      showError(cause)
    }
  }

  /** 结论 → 中文 */
  const conclusionLabel = (value?: string) =>
    CONCLUSION_OPTIONS.find((option) => option.value === (value ?? 'PENDING'))?.label ?? '待定'

  /**
   * **生成**（S-194 ④）：
   * - **正式报告**：逐条调后端 `report-doc` 再拼接——**这样才用得上「报告模板」**（模板/占位符在
   *   服务端替换，一处产出）；此前是前端自拼一张表，报告模板对它完全不生效；
   * - **日报 / 邮件**：仍是前端的**多记录概览表**（本就不是正式报告）。
   */
  async function generate(kind: 'report' | 'daily' | 'mail') {
    const picked = rows.filter((row) => selectedIds.includes(row.id))
    if (picked.length === 0) {
      return
    }
    const rate = (row: Execution) => (row.reportId && row.errorRate != null
      ? `${((1 - row.errorRate) * 100).toFixed(2)}%` : '—')

    if (kind === 'report') {
      setGenBusy(true)
      try {
        const parts: string[] = [
          '# 性能测试报告', '', `生成时间：${new Date().toLocaleString()}`, `记录条数：${picked.length}`, '',
        ]
        for (const row of picked) {
          const doc = await http.post<{ content: string }>(`/api/v1/executions/${row.id}/report-doc`, {})
          parts.push(`---\n\n## ${recordName(row)}（执行 #${row.id}）\n\n${doc?.content ?? '（无内容）'}\n`)
        }
        downloadText(parts.join('\n'), '性能测试报告')
        message.success(`已生成「性能测试报告」（${picked.length} 条，经报告模板）`)
      } catch (cause) {
        showError(cause)
      } finally {
        setGenBusy(false)
      }
      return
    }

    const title = (kind === 'daily' ? '性能测试日报' : '性能测试报告')
    const body = [
      `# ${title}`,
      '',
      `生成时间：${new Date().toLocaleString()}`,
      `记录条数：${picked.length}`,
      '',
      '| 记录 | 状态 | 结论 | 成功率 | 开始时间 |',
      '|---|---|---|---|---|',
      ...picked.map((row) => `| ${recordName(row)} | ${STATUS_LABEL[row.status] ?? row.status} | `
        + `${conclusionLabel(row.conclusion)} | ${rate(row)} | ${row.startTime ?? '—'} |`),
      '',
    ].join('\n')
    if (kind === 'mail') {
      window.location.href = `mailto:?subject=${encodeURIComponent(title)}&body=${encodeURIComponent(body)}`
      return
    }
    downloadText(body, title)
    message.success(`已生成「${title}」（${picked.length} 条）`)
  }

  /** 文本 → 下载 `.md`（生成报告的两种出口共用）。 */
  function downloadText(text: string, title: string) {
    const url = URL.createObjectURL(new Blob([text], { type: 'text/markdown;charset=utf-8' }))
    const link = document.createElement('a')
    link.href = url
    link.download = `${title}-${Date.now()}.md`
    link.click()
    URL.revokeObjectURL(url)
  }

  /** 筛选：编排 / 场景 / 状态 / 结论 / 执行时间一起过一遍（列表与趋势共用这一份） */
  const visible = useMemo(() => rows.filter((row) => {
    if (listPlan !== 'all' && (row.planName ?? '') !== listPlan) {
      return false
    }
    if (listScenario !== 'all' && row.scenarioId !== listScenario) {
      return false
    }
    if (listIteration !== 'all' && row.iterationId !== listIteration) {
      return false
    }
    if (listStatus !== 'all' && row.status !== listStatus) {
      return false
    }
    if (listConclusion !== 'all' && (row.conclusion ?? 'PENDING') !== listConclusion) {
      return false
    }
    if (listRange) {
      const day = (row.startTime ?? row.createTime ?? '').slice(0, 10)
      if (!day || day < listRange[0] || day > listRange[1]) {
        return false
      }
    }
    return true
  }), [rows, listPlan, listScenario, listIteration, listStatus, listConclusion, listRange])

  /** 场景下拉候选项（取自现有执行记录里的不同场景） */
  const scenarioOptions = useMemo(() => {
    const seen = new Map<number, string>()
    rows.forEach((row) => {
      if (row.scenarioId) {
        seen.set(row.scenarioId, row.scenarioName ?? `场景 #${row.scenarioId}`)
      }
    })
    return [...seen.entries()].map(([value, label]) => ({ value, label }))
  }, [rows])

  /** **编排**下拉候选项（S-154） */
  const planOptions = useMemo(() => {
    const seen = new Set<string>()
    rows.forEach((row) => {
      if (row.planName) {
        seen.add(row.planName)
      }
    })
    return [...seen].sort().map((label) => ({ value: label, label }))
  }, [rows])

  /**
   * **内建跨执行趋势**：选定一个具体场景后，把该场景**已回传结果**的执行按时间排序，
   * 画平均 TPS / 平均响应时间 / 成功率 / 并发。数据就来自列表本身（`avgTps`/`avgRt`/`errorRate`/`users`），
   * 不需要任何外部依赖——这是「内建图表」相对 Grafana 的价值：没接数据看板也能看。
   */
  const crossRun = useMemo(() => {
    if (listScenario === 'all') {
      return null
    }
    const picked = visible
      .filter((row) => row.reportId || row.avgTps != null || row.avgRt != null)
      .slice()
      .sort((a, b) => (a.startTime ?? a.createTime ?? '').localeCompare(b.startTime ?? b.createTime ?? ''))
    if (picked.length === 0) {
      return null
    }
    const indexLabels = picked.map(runTimeLabel)
    const pointsOf = (pick: (row: Execution) => number) =>
      picked.map((row, index) => ({ x: index, y: pick(row) }))
    return {
      count: picked.length,
      labels: indexLabels,
      tps: pointsOf((row) => Number(row.avgTps ?? 0)),
      rt: pointsOf((row) => Number(row.avgRt ?? 0)),
      rate: pointsOf((row) => (row.errorRate == null ? 100 : (1 - row.errorRate) * 100)),
      users: pointsOf((row) => Number(row.users ?? 0)),
    }
  }, [visible, listScenario])

  const xLabel = useCallback((value: number) => {
    const index = Math.round(value)
    return crossRun?.labels[index] ?? ''
  }, [crossRun])

  /** 列定义：数字列右对齐且可排序；空值由 DataTable 统一兜「—」（0 不算空） */
  const columns: DataTableColumn<Execution>[] = [
    {
      title: '名称', dataIndex: 'scenarioName', width: 300, ellipsis: true, sortable: true,
      render: (_: string, row) => (
        <Space orientation="vertical" size={0}>
          <Typography.Link onClick={() => navigate(`/perf/records/${row.id}`)}>
            {recordName(row)}
          </Typography.Link>
          {row.note ? (
            <Typography.Text type="secondary" style={{ fontSize: 12 }} ellipsis>
              {row.note}
            </Typography.Text>
          ) : null}
        </Space>
      ),
    },
    {
      title: '编排', dataIndex: 'planName', width: 180, ellipsis: true, sortable: true,
      render: (value: string | undefined, row) => (value
        ? <Space orientation="vertical" size={0}>
            <Typography.Text>{value}</Typography.Text>
            {row.planRunId
              ? <Typography.Text type="secondary" style={{ fontSize: 12 }}>运行 #{row.planRunId}</Typography.Text>
              : null}
          </Space>
        : <Typography.Text type="secondary">—（直接执行脚本）</Typography.Text>),
    },
    {
      title: '状态', dataIndex: 'status', width: 150,
      render: (value: string, row) => (
        <Space orientation="vertical" size={2}>
          <Tag color={STATUS_COLOR[value]}>{STATUS_LABEL[value] ?? value}</Tag>
          {(value === 'RUNNING' || (value === 'PENDING' && row.progressPct !== undefined && row.progressPct !== null))
            && (
              <ProgressLine pct={row.progressPct ?? 0} snapshot={row.progressJson} />
            )}
        </Space>
      ),
    },
    {
      title: '结论', dataIndex: 'conclusion', width: 140,
      render: (value: string | undefined, row) => (
        <Tooltip title={row.conclusionNote ?? ''}>
          <Select
            size="small"
            style={{ width: 110 }}
            disabled={!canManage}
            value={value ?? 'PENDING'}
            options={CONCLUSION_OPTIONS}
            onChange={(state: string) => void saveConclusion([row.id], state, row.conclusionNote)}
          />
        </Tooltip>
      ),
    },
    {
      title: '成功率', key: 'rate', width: 100, align: 'right' as const, sortable: true,
      render: (_: unknown, row) => (row.reportId && row.errorRate !== undefined && row.errorRate !== null
        ? <Typography.Text type={row.errorRate > 0 ? 'danger' : undefined}>
            {((1 - row.errorRate) * 100).toFixed(2)}%
          </Typography.Text>
        : <Typography.Text type="secondary">—</Typography.Text>),
    },
    { title: 'TPS', dataIndex: 'avgTps', width: 90, align: 'right' as const, sortable: true,
      render: (value?: number) => value?.toFixed(2) ?? '—' },
    { title: '平均RT', dataIndex: 'avgRt', width: 100, align: 'right' as const, sortable: true,
      render: (value?: number) => (value == null ? '—' : `${Math.round(value)}ms`) },
    { title: '执行人', dataIndex: 'operator', width: 110, ellipsis: true, sortable: true },
    {
      title: '执行机', dataIndex: 'nodeName', width: 140, ellipsis: true, sortable: true,
      render: (value: string | undefined, row) => value || (row.nodeId ? `#${row.nodeId}` : '—'),
    },
    {
      // 所属项目迭代（S-194）：列表本已带出 iterationName，此前无列、也无处设置归属
      title: '迭代', dataIndex: 'iterationName', width: 140, ellipsis: true, sortable: true,
      render: (value?: string) => value || <Typography.Text type="secondary">未归入</Typography.Text>,
    },
    { title: '开始时间', dataIndex: 'startTime', width: 170, sortable: true },
    {
      title: '操作', key: 'actions', width: 260, fixed: 'right' as const,
      resizable: false, alwaysShow: true,
      render: (_: unknown, row: Execution) => (
        <Space size={2}>
          <Button type="link" onClick={() => navigate(`/perf/records/${row.id}`)}>详情</Button>
          <Button type="link" onClick={() => navigate(`/perf/scenario/${row.scenarioId}`)}>编辑场景</Button>
          <Button type="link" onClick={() => void exportExecution(row)}>导出</Button>
          {(row.status === 'PENDING' || row.status === 'RUNNING') && (
            <Popconfirm title={`停止执行 #${row.id}？`} onConfirm={() => void stopExecution(row)}>
              <Button type="link" danger>停止</Button>
            </Popconfirm>
          )}
        </Space>
      ),
    },
  ]

  return (
    <Card
      title={<PageTitle text="测试记录" topic="spec-performance.records" />}
      extra={(
        <Space>
          <Button onClick={() => navigate('/perf/report-templates')}>报告模板</Button>
          <Button
            disabled={!canManage || selectedIds.length === 0}
            onClick={() => { setIterValue(undefined); setIterOpen(true) }}>
            归入迭代{selectedIds.length > 0 ? `（${selectedIds.length}）` : ''}
          </Button>
          <Button
            disabled={!canManage || selectedIds.length === 0}
            loading={autoBusy}
            onClick={() => void autoConclusion()}>
            自动结论{selectedIds.length > 0 ? `（${selectedIds.length}）` : ''}
          </Button>
          <Dropdown
            disabled={!canManage || selectedIds.length === 0 || genBusy}
            menu={{
              items: [
                { key: 'report', label: '生成正式报告（经报告模板）', onClick: () => void generate('report') },
                { key: 'daily', label: '生成日报（概览表）', onClick: () => void generate('daily') },
                { key: 'mail', label: '发送邮件', onClick: () => void generate('mail') },
              ],
            }}
          >
            <Button loading={genBusy} disabled={!canManage || selectedIds.length === 0}>
              生成{selectedIds.length > 0 ? `（${selectedIds.length}）` : ''} <DownOutlined style={{ fontSize: 10 }} />
            </Button>
          </Dropdown>
          <Button icon={<ReloadOutlined />} onClick={() => void load()} loading={loading}>刷新</Button>
        </Space>
      )}
    >
      {/* 筛选条：**唯一一份**（此前列表 / 图表两页签各一套，同一件事选两遍） */}
      <Space wrap size={12} style={{ marginBottom: 12 }}>
        <Space size={6}>
          <Typography.Text type="secondary">编排</Typography.Text>
          <Select style={{ width: 200 }} value={listPlan} onChange={setListPlan}
            options={[{ value: 'all', label: '全部编排' }, ...planOptions]} />
        </Space>
        <Space size={6}>
          <Typography.Text type="secondary">场景</Typography.Text>
          <Select style={{ width: 200 }} value={listScenario} onChange={setListScenario}
            options={[{ value: 'all', label: '全部场景' }, ...scenarioOptions]} />
        </Space>
        <Space size={6}>
          <Typography.Text type="secondary">迭代</Typography.Text>
          <Select style={{ width: 180 }} value={listIteration} onChange={setListIteration}
            options={[{ value: 'all', label: '全部迭代' },
              ...iterations.map((item) => ({ value: item.id, label: item.name }))]} />
        </Space>
        <Space size={6}>
          <Typography.Text type="secondary">状态</Typography.Text>
          <Select style={{ width: 140 }} value={listStatus} onChange={setListStatus}
            options={[{ value: 'all', label: '全部状态' },
              ...Object.entries(STATUS_LABEL).map(([value, label]) => ({ value, label }))]} />
        </Space>
        <Space size={6}>
          <Typography.Text type="secondary">结论</Typography.Text>
          <Select style={{ width: 130 }} value={listConclusion} onChange={setListConclusion}
            options={[{ value: 'all', label: '全部结论' }, ...CONCLUSION_OPTIONS]} />
        </Space>
        <Space size={6}>
          <Typography.Text type="secondary">执行时间</Typography.Text>
          <DatePicker.RangePicker
            onChange={(_, strings) => setListRange(strings[0] && strings[1] ? [strings[0], strings[1]] : null)} />
        </Space>
      </Space>

      {/* 趋势区（主视觉，Grafana 风格摆法）：选定场景后画该场景**历次执行**的趋势。
          **默认内建图表**（不依赖外部）；接了 Grafana 可切到它的面板——两法并存。 */}
      <Card
        size="small"
        title="趋势（该场景历次执行）"
        style={{ marginBottom: 12 }}
        extra={(
          <Segmented
            size="small"
            value={trendMode}
            onChange={(value) => setTrendMode(value as 'builtin' | 'grafana')}
            options={[
              { value: 'builtin', label: '内建图表' },
              { value: 'grafana', label: 'Grafana', disabled: !grafana },
            ]}
          />
        )}
      >
        {listScenario === 'all' ? (
          <Alert type="info" showIcon message="选一个具体场景，查看它历次执行的趋势" />
        ) : trendMode === 'grafana' && grafana ? (
          <GrafanaBoardCard
            config={grafana}
            panels={[{ panel: 'perfTrend', title: '该场景：历次执行趋势', height: 320 }]}
            vars={{ scenario: listScenario }}
          />
        ) : crossRun === null ? (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="该场景没有已回传结果的执行" />
        ) : (
          <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              共 {crossRun.count} 次执行（按开始时间排序）
            </Typography.Text>
            <PerfTrendChart title="平均 TPS" unit="次/秒" points={crossRun.tps} color="#1677ff" xLabel={xLabel} />
            <PerfTrendChart title="平均响应时间" unit="ms" points={crossRun.rt} color="#52c41a" xLabel={xLabel} />
            <PerfTrendChart title="成功率" unit="%" points={crossRun.rate} color="#faad14" xLabel={xLabel}
              formatY={(value) => `${value.toFixed(1)}%`} />
            <PerfTrendChart title="并发用户数" unit="线程" points={crossRun.users} color="#722ed1" xLabel={xLabel} />
          </Space>
        )}
      </Card>

      <DataTable<Execution>
        tableKey="perf.records"
        user={user}
        rowKey="id"
        size="middle"
        loading={loading}
        dataSource={visible}
        columns={columns}
        search={{
          placeholder: '搜索场景 / 执行人 / 备注',
          localFields: ['scenarioName', 'operator', 'note', (row) => STATUS_LABEL[row.status] ?? ''],
        }}
        pagination={{ pageSize: 20, showSizeChanger: false, showTotal: (total) => `共 ${total} 条` }}
        rowSelection={{
          selectedRowKeys: selectedIds,
          onChange: (keys) => setSelectedIds(keys as number[]),
        }}
      />

      {/* 归入迭代（S-194）：批量把勾选记录归到某项目迭代；「清除归属」解绑 */}
      <Modal
        title="归入迭代"
        open={iterOpen}
        onCancel={() => setIterOpen(false)}
        confirmLoading={iterSaving}
        okText="确定"
        okButtonProps={{ disabled: !canManage || iterValue === undefined }}
        onOk={() => void assignIteration()}
        destroyOnHidden
      >
        <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
          <Typography.Text type="secondary">
            把勾选的 {selectedIds.length} 条记录归入某项目迭代；选「清除归属」则解绑。
          </Typography.Text>
          <Select
            style={{ width: '100%' }}
            placeholder="选择迭代"
            value={iterValue}
            options={[
              ...iterations.map((item) => ({ value: item.id, label: item.name })),
              { value: 'none' as const, label: '— 清除归属 —' },
            ]}
            onChange={(value: number | 'none') => setIterValue(value)}
          />
        </Space>
      </Modal>
    </Card>
  )
}
