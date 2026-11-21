import type { ReactNode } from 'react'
import { Popover, Space, Tag, Typography } from 'antd'
import { ApartmentOutlined, ExclamationCircleOutlined } from '@ant-design/icons'
import type { DataNode } from 'antd/es/tree'
import type { AdvancedSettings } from './CapabilityOverride'

// **场景编辑页的模型层**（S-217Ⓑ 前置拆分，S-210 口径：只搬家不改行为）：
// 类型 / 常量 / 纯函数 / 纯展示件（DebugStat、DiagnosticsTag）——从 PerfScenarioEditor.tsx 原样迁出，
// 不改任何实现；页面本体见 ../PerfScenarioEditor.tsx。
export interface ScenarioFile { id: number; kind: string; filename: string; size?: number; createTime?: string; active?: number; enabled?: number }
export interface ScriptVersion { id: number; version: number; filename: string; note?: string; creator?: string; createTime?: string; active?: number }
export interface ThreadGroup { id: number; name: string; numThreads?: number; rampUpSec?: number; durationSec?: number; selected?: number }
/** `.jmx` 元件树节点（只取线程组的名字与类型，给「压力配置」的测试单元表用） */
export interface ScriptNode { name: string; type: string; children?: ScriptNode[] }

/** script-tree 契约兜底：main 实测=裸数组；若后端包成 {nodes:[…]}（rust 分支形态）也能取——
 *  两种形态都不会把对象喂给 for…of（那是整页崩的根源，S-32 / 上游 P-16）。 */
export function treeRowsAsNodes(rows: unknown): ScriptNode[] {
  if (Array.isArray(rows)) {
    return rows as ScriptNode[]
  }
  const wrapped = rows as { nodes?: ScriptNode[] } | null | undefined
  return wrapped?.nodes ?? []
}
/** 一个标量属性（`stringProp` / `boolProp` / `intProp`…） */
export interface JmxProp { tag: string; name: string; value?: string }
/** 元件树节点：`id` 是**地址**（如 `0/1/2`），编辑时按它找回去 */
export interface JmxNode {
  id: string
  name: string
  type: string
  /** 元件种类（后端判定：PLAN / THREAD / SAMPLER / CONTROLLER / CONFIG…），右键「添加」按它过滤 */
  kind?: string | null
  enabled?: boolean
  attrs?: Record<string, string>
  props?: JmxProp[]
  /** 嵌套属性（collectionProp 等）——只读，界面只列出来 */
  collections?: string[]
  children?: JmxNode[]
}

/** 可选日志级别（与 JMeter / log4j2 同一套词）；默认 ERROR —— 与 JMeter 默认一致，只记错误不刷屏 */
export const LOG_LEVEL_OPTIONS = ['OFF', 'FATAL', 'ERROR', 'WARN', 'INFO', 'DEBUG', 'TRACE', 'ALL'].map((level) => ({
  value: level, label: level,
}))
/** 高级配置：域名绑定（域名 → 压测机 hosts） */
export interface DomainBinding { domain: string; ip: string; enabled: boolean }
/** 脚本管理：CSVDataSet（每个参数化文件一行） */
export interface CsvDataSet { fileId: number; filename: string; split: boolean; includeHeader: boolean }
/** 高级配置：变量（自定义变量 / JMeter Properties / System Properties 同一形状） */
export interface Variable { name: string; value?: string; enabled: boolean }
/**
 * 高级配置：**结果输出（自定义 JMeter 后端监听器）**——把压测样本实时写到外部数据源。
 * `columns` 是「逻辑字段:目标列名」的映射串，**表结构由此可配置**。
 */
export interface ResultSink {
  enabled: boolean
  /** MYSQL / INFLUXDB / KAFKA / MQ */
  sinkType: string
  /** MySQL: jdbc URL；InfluxDB: HTTP 基址；Kafka: bootstrap host:9092；MQ: HTTP 地址 */
  endpoint?: string
  /** InfluxDB: 库名；Kafka: topic（默认 perf.samples）；MQ: topic */
  target?: string
  username?: string
  /** 口令 / token（回显为 ******，不改即保留原值） */
  secret?: string
  /** 口令外置（TD-4）：给出环境变量名则库里**只存引用**（`env:名字`），不落明文 */
  secretEnv?: string | null
  /** 目标表 / measurement */
  table?: string
  columns?: string
  batchSize?: number
}
/** 结果输出的默认字段映射（与后端 `AdvancedGet.DEFAULT_COLUMNS` 一致） */
export const DEFAULT_RESULT_COLUMNS =
  'time:ts,label:label,elapsed:elapsed,responseCode:response_code,success:success,' +
  'thread:thread_name,bytes:bytes,latency:latency,url:url,executionId:execution_id'
export const DEFAULT_RESULT_SINK: ResultSink = {
  enabled: false, sinkType: 'MYSQL', endpoint: '', target: '', username: '', secret: '', secretEnv: null,
  table: 'perf_sample', columns: DEFAULT_RESULT_COLUMNS, batchSize: 100,
}
/** 各数据源「地址」输入框的占位提示 */
export const RESULT_ENDPOINT_PLACEHOLDER: Record<string, string> = {
  MYSQL: 'jdbc:mysql://host:3306/db',
  INFLUXDB: 'http://host:8086',
  KAFKA: 'kafka:9092',
  RABBITMQ: 'host:5672',
  MQ: 'http://host:8080/collect',
}
/**
 * 高级配置：**执行引擎版本选择**——指定 JMeter / JDK 的**安装目录名**（执行机 baseDir 下的一级子目录名）。
 * 指定了就走**外部进程**引擎（可更换 JMeter 与 JDK 版本）；留空则用执行机默认。
 */
/**
 * **S-222**：加两个 packId——「选了哪个**已登记的安装包**」。此前只能自由填目录名，
 * 与 `perf_engine_pack` **零关联**（填错了平台不报错，跑到执行机才炸「版本目录不存在」）。
 * 选了包 → 服务端**从包回填**目录名（`jmeter` / `jdk` 两列仍存目录名 ⇒
 * `ExecutionClaim` 与 agent 一行不改）；不选包 → 仍可自由填（执行机上手工装的环境）。
 */
export interface EngineConfig { jmeter: string; jdk: string; jmeterPackId?: number | null; jdkPackId?: number | null }
export const DEFAULT_ENGINE: EngineConfig = { jmeter: '', jdk: '' }
/** `GET .../advanced` 的整体形状 */
export interface AdvancedResponse {
  settings?: AdvancedSettings
  domains?: DomainBinding[]
  csvDataSets?: CsvDataSet[]
  variables?: Record<string, Variable[]>
  resultSink?: ResultSink
  engine?: EngineConfig
}
export interface Diagnostic { level: string; message: string }
/** 调试运行里的一行取样器统计（来自 `.../executions/{id}/report`） */
export interface DebugSampler {
  id: number; label: string; samples: number; failures: number
  errorRate?: number; avgRt?: number; p95Rt?: number
}
/** 调试运行里的一条错误聚合 */
export interface DebugError { id: number; sampler: string; errorType?: string; message?: string; count: number }
/** 调试运行的实时状态（轮询 `GET /api/v1/executions` 得到的那一行） */
export interface DebugRun {
  id: number; status: string; progressPct?: number; snapshot?: string
  totalSamples?: number; errorRate?: number; avgRt?: number; avgTps?: number
}
/** 终态：到了就不再轮询 */
export const DEBUG_DONE = ['DONE', 'FAILED', 'STOPPED', 'SUCCESS']
/** 调试结果里的一格统计（标签在上、值在下） */
export function DebugStat({ label, value }: { label: string; value: ReactNode }) {
  return (
    <span style={{ display: 'inline-flex', flexDirection: 'column' }}>
      <Typography.Text type="secondary" style={{ fontSize: 12 }}>{label}</Typography.Text>
      <Typography.Text strong>{value}</Typography.Text>
    </span>
  )
}
/** 脚本确认项（自动判定 + 人工复核） */
export interface CheckItem {
  key: string
  label: string
  desc?: string
  autoSatisfied: boolean
  evidence?: string[]
  satisfied: boolean
  reviewed?: boolean
  note?: string
}
/**
 * 可添加的 JMeter 元件目录项（右键「添加 ▸ 类别 ▸ 元件」用）。
 * `category` 是 JMeter 的元件类别（取样器 / 逻辑控制器 / 断言…），`parents` 是**允许挂载的父元件种类**
 * （`PLAN` / `THREAD` / `SAMPLER` / `CONTROLLER`…）——菜单按当前节点的 `kind` 过滤，后端插入前再校验一次。
 */
export interface CatalogItem { key: string; label: string; category: string; parents: string[] }
/** 一个线程组的压力配置（对应 JMeter 线程组参数） */
export interface PressureRow {
  groupName: string
  /** 线程组勾选态（S-39：读侧不再按它过滤，0=未勾选——前端显隐与执行过滤用） */
  selected?: number
  users?: number
  /** ITERATION（按迭代次数）/ DURATION（按持续时间） */
  mode: string
  loops?: number
  durationSec?: number
  rampUpSec?: number
  /** 阶梯加压步长（秒）：>0 时按步长阶梯加压 */
  stepSec?: number
  delaySec?: number
  onError: string
  /** RPS 限制：开启与上限 */
  rpsEnabled?: boolean
  rpsLimit?: number
}

/** 元件树节点：在 antd `DataNode` 上带上元件元信息，供 `titleRender` 画图标与右键菜单 */
export interface EditorTreeNode extends DataNode {
  elemName: string
  elemType: string
  /** 元件种类（后端给）：决定右键「添加」里能挂哪些元件 */
  elemKind?: string | null
  elemEnabled: boolean
}

/** 元件树 → antd Tree（key 用**地址**；标题交给 `titleRender` 画，这里只带元信息） */
export function toEditorTreeData(nodes: JmxNode[]): EditorTreeNode[] {
  return nodes.map((node) => ({
    key: node.id,
    title: node.name,
    elemName: node.name,
    elemType: node.type,
    elemKind: node.kind ?? null,
    elemEnabled: node.enabled !== false,
    children: node.children && node.children.length > 0 ? toEditorTreeData(node.children) : undefined,
  }))
}

/**
 * 元件类名 → 图标 / 颜色（JMeter 的元件树按「取样器 / 控制器 / 定时器 / 断言 / 配置元件 / 监听器」
 * 分类给不同图标，这里照做，认不出的给个通用图标）。
 */
export function elementIcon(type: string): { node: ReactNode; color: string; kind: string } {
  const t = (type ?? '').toLowerCase()
  if (t.includes('threadgroup')) {
    return { node: <ApartmentOutlined />, color: '#1677ff', kind: '线程组' }
  }
  if (t.includes('sampler')) {
    return { node: <ApartmentOutlined />, color: '#52c41a', kind: '取样器' }
  }
  if (t.includes('controller')) {
    return { node: <ApartmentOutlined />, color: '#722ed1', kind: '逻辑控制器' }
  }
  if (t.includes('timer')) {
    return { node: <ApartmentOutlined />, color: '#fa8c16', kind: '定时器' }
  }
  if (t.includes('assertion')) {
    return { node: <ApartmentOutlined />, color: '#eb2f96', kind: '断言' }
  }
  if (t.includes('resultcollector') || t.includes('listener') || t.includes('visualizer')) {
    return { node: <ApartmentOutlined />, color: '#13c2c2', kind: '监听器' }
  }
  if (t.includes('csvdataset') || t.includes('config')) {
    return { node: <ApartmentOutlined />, color: '#a0d911', kind: '配置元件' }
  }
  return { node: <ApartmentOutlined />, color: '#8c8c8c', kind: '元件' }
}

export function findNode(nodes: JmxNode[], path: string): JmxNode | undefined {
  for (const node of nodes) {
    if (node.id === path) {
      return node
    }
    const found = findNode(node.children ?? [], path)
    if (found) {
      return found
    }
  }
  return undefined
}

/** 「同名文件覆盖提示」的用户偏好（本机记住「不再提示」；工作 C） */
export const SKIP_OVERWRITE_KEY = 'hermitix-orbit.perf.skip-overwrite-confirm'

/** 资源文件类型（脚本走「选择脚本」弹窗，不在这里选） */
export const RESOURCE_KINDS = [
  { value: 'DATA', label: '参数化文件（.csv / .txt / .zip）' },
  { value: 'JAR', label: '扩展包（.jar / .so / .dll）' },
]
/**
 * 上传时按类型限制可选的文件（与服务端的后缀校验一致）。
 * 脚本类：JMX / JS 有固定后缀；SCRIPT 是**通用**脚本 kind——accept 按引擎 ext 现算
 * （见 {@link scriptAcceptOf}），不在这里写死。
 */
export const KIND_ACCEPT: Record<string, string> = {
  JMX: '.jmx',
  JS: '.js',
  DATA: '.csv,.txt,.zip',
  JAR: '.jar,.so,.dll,.dylib',
}
export const KIND_LABEL: Record<string, string> = {
  JMX: 'JMX', JS: 'JS 脚本', SCRIPT: '脚本文件',
  DATA: '参数化文件', JAR: '扩展包', CONFIG: '配置文件', HOSTS: 'hosts',
}

/**
 * 引擎脚本格式 → 脚本文件的 kind（S-217Ⓑ：上传 / 列表过滤**同一处定义**，不再写死 'JMX'）：
 * jmx→JMX；js 类（k6 / javascript）→JS；其余（gatling / locust…）→SCRIPT（accept 按引擎 ext 现算）。
 */
export function scriptKindFor(scriptFormat: string): string {
  const format = (scriptFormat ?? '').trim().toLowerCase()
  if (format === 'jmx') {
    return 'JMX'
  }
  if (format === 'js' || format === 'javascript' || format === 'k6') {
    return 'JS'
  }
  return 'SCRIPT'
}

/** 脚本上传的 accept：JMX / JS 查固定表；SCRIPT 按引擎 ext 现算（认不出 ext 则不限）。 */
export function scriptAcceptOf(scriptFormat: string, engineExt?: string): string {
  const kind = scriptKindFor(scriptFormat)
  if (kind !== 'SCRIPT') {
    return KIND_ACCEPT[kind] ?? ''
  }
  const ext = (engineExt ?? '').replace(/^\./, '').trim().toLowerCase()
  return ext ? '.' + ext : ''
}

/** 脚本格式的**短名**（弹窗标题 / 空态用）：JMX / JS / 扩展名大写（SCALA / PY…）；认不出时用格式本名。 */
export function scriptFormatLabel(scriptFormat: string, engineExt?: string): string {
  const kind = scriptKindFor(scriptFormat)
  if (kind === 'JMX' || kind === 'JS') {
    return kind
  }
  const ext = (engineExt ?? '').replace(/^\./, '').trim()
  if (ext) {
    return ext.toUpperCase()
  }
  return (scriptFormat ?? '').trim().toUpperCase() || '脚本'
}



/** Base64 → 文本（UTF-8 安全，别用 atob 直接当字符串——中文会花） */
export function b64ToText(b64: string): string {
  const binary = atob(b64)
  const bytes = new Uint8Array(binary.length)
  for (let index = 0; index < binary.length; index += 1) {
    bytes[index] = binary.charCodeAt(index)
  }
  return new TextDecoder().decode(bytes)
}

/** 文本 → Base64（与上对称） */
export function textToB64(text: string): string {
  const bytes = new TextEncoder().encode(text)
  let binary = ''
  bytes.forEach((value) => { binary += String.fromCharCode(value) })
  return btoa(binary)
}
export const LEVEL_TYPE: Record<string, 'success' | 'warning' | 'info' | 'error'> = {
  ok: 'success', warn: 'warning', info: 'info', error: 'error',
}
/** 校验级别的中文名（脚本编辑器标题栏的明细里用） */
export const DIAGNOSTIC_LABEL: Record<string, string> = { ok: '通过', warn: '警告', info: '提示', error: '错误' }

/**
 * 脚本校验结果的**紧凑标识**（放在编辑器标题栏）：点开才显示明细。
 *
 * <p>以前是「每个问题一条 Alert 横条」铺在顶部，正向结果也占一大块、可读性差；
 * 这里只留一个标签——颜色与文案一眼看出有没有问题，明细按需展开。</p>
 *
 * <p>**无问题时什么都不显示**：「校验通过」这个正向图标已移除（需求 28-2b）——有问题才提示，没问题是常态、不必刷存在感。</p>
 */
export function DiagnosticsTag({ items }: { items: Diagnostic[] | null }) {
  if (items === null) {
    return <Tag>校验中…</Tag>
  }
  if (items.length === 0) {
    return null
  }
  const errors = items.filter((item) => item.level === 'error').length
  const warnings = items.filter((item) => item.level === 'warn').length
  const color = errors > 0 ? 'red' : warnings > 0 ? 'orange' : 'blue'
  const text = errors > 0 ? `${errors} 处错误` : warnings > 0 ? `${warnings} 处警告` : `${items.length} 处提示`
  return (
    <Popover
      trigger="click"
      placement="bottomLeft"
      title="脚本校验"
      content={(
        <Space orientation="vertical" size={6} style={{ display: 'flex', maxWidth: 460, maxHeight: 320, overflow: 'auto' }}>
          {items.map((item, index) => (
            <Space key={index} size={8} align="start">
              <Tag color={LEVEL_TYPE[item.level] ?? 'default'} style={{ marginInlineEnd: 0 }}>
                {DIAGNOSTIC_LABEL[item.level] ?? item.level}
              </Tag>
              <Typography.Text style={{ fontSize: 13 }}>{item.message}</Typography.Text>
            </Space>
          ))}
        </Space>
      )}
    >
      <Tag color={color} icon={<ExclamationCircleOutlined />} style={{ cursor: 'pointer' }}>{text}</Tag>
    </Popover>
  )
}
/** 高级配置里的三组变量（与 MeterSphere 的三块表格对应） */
export const VARIABLE_SECTIONS = [
  { kind: 'ENV', label: '自定义变量' },
  { kind: 'JMETER', label: 'JMeter Properties' },
  { kind: 'SYSTEM', label: 'System Properties' },
]
