import { Fragment, useCallback, useEffect, useMemo, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import {
  AutoComplete, Button, Card, Checkbox, ConfigProvider, Divider, Dropdown, Empty, Form, Input, InputNumber, Modal, Popconfirm, Progress, Segmented, Select, Space, Switch, Table, Tabs, Tag, Tooltip, Tree, Typography, Upload, message, theme,
} from 'antd'
import type { MenuProps } from 'antd'
import {
  ArrowLeftOutlined, CopyOutlined, DeleteOutlined, DownloadOutlined,
  DownOutlined, EditOutlined, EyeInvisibleOutlined, EyeOutlined,
  FileTextOutlined, FunctionOutlined, PlayCircleOutlined, PlusOutlined,
  ReloadOutlined, UpOutlined, UploadOutlined,
} from '@ant-design/icons'
import { CodeEditor, ConceptHint, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import {
  ScriptVersionHistory, editorPalette, filterDiagnostics, useEditorPrefs, useResolvedTheme,
  type ScriptVersionRow,
} from './ScriptEditorOptions'
import CapabilityOverride, { useCapabilitySet } from './CapabilityOverride'
import type { AdvancedSettings } from './CapabilityOverride'
import { editorLanguageOf, isEditableText, snapshotText, statusColor } from './perfEditorUtils'
import JmxElementPanel from './JmxElementPanel'
import FunctionHelper from './FunctionHelper'
import { detectEngine } from './ScriptDetect'
import type { EngineMeta } from './ScriptDetect'
import EngineVersionPicker from './EngineVersionPicker'
import ListenerWhitelist from './ListenerWhitelist'
import { useScenarioFiles } from './useScenarioFiles'
import { useTestUnits } from './useTestUnits'
import ScenarioFilePickers from './ScenarioFilePickers'
import { useScriptEditor } from './useScriptEditor'
import ScriptEditorModal from './ScriptEditorModal'
import SceneTab from './SceneTab'
import { useAdvancedConfig } from './useAdvancedConfig'
import AdvancedTab from './AdvancedTab'

/**
 * **场景编辑页**（独立整页，界面参照 MeterSphere；路由 `/perf/scenario/:id`）。
 *
 * <pre>
 * 顶部：[← 返回] 测试名称 [输入框 0/255]  版本 v2   [保存] [取消]
 * ┌ 脚本管理 ───────────────────────────────────────────────────────────────┐
 * │ 脚本：[+ 加载脚本]  脚本版本 [下拉]  [查看脚本] [脚本确认表]            │
 * │   压力配置的单元表（列随引擎自适应自称，见 SceneTab/AdvancedTab 拆分模块；S-106）│
 * │ 资源文件：[+ 加载文件]                                                  │
 * │   文件名 | 类型 | 大小 | 上传时间 | 状态 | CSV 分割 | 包含表头 | 操作     │
 * │   （参数化文件的 CSV 设置**并进资源文件表**，不再单列一块）               │
 * ├ 压力配置 ───────────────────────────────────────────────────────────────┤
 * │ 资源池 + 线程组并行/顺序 + 逐线程组压力参数（随顶部保存）                      │
 * ├ 高级配置 ───────────────────────────────────────────────────────────────┤
 * │ 高级配置：通用块（超时/响应码 · 日志级别 · 参数化文件）＋能力块（按引擎声明显隐，S-108）│
 * │  （脚本正文与脚本版本不在这里——脚本版本用「脚本管理」顶部的下拉框切换）  │
 * └────────────────────────────────────────────────────────────────────────┘
 * </pre>
 *
 * 「监控配置」**不在这里**：被监控服务器（node_exporter）是**工作空间级**，见顶部导航的
 * `/perf/monitors`（{@link PerfMonitors}）。
 *
 * **测试脚本不直接挂编排**（S-192）：编排只引用**场景**——「加入编排」是**场景设计**页的动作，
 * 不在这里。本页只管把一段脚本配好：脚本正文（引擎由内容识别）/ 压力组 / 高级配置。
 */
import ScenarioEnvVars from './ScenarioEnvVars'
import {
  DEBUG_DONE, DEFAULT_ENGINE, DEFAULT_RESULT_SINK, LOG_LEVEL_OPTIONS, RESOURCE_KINDS,
  KIND_ACCEPT, KIND_LABEL, RESULT_ENDPOINT_PLACEHOLDER, SKIP_OVERWRITE_KEY, VARIABLE_SECTIONS,
  b64ToText, textToB64, treeRowsAsNodes, toEditorTreeData, elementIcon, findNode, DebugStat, DiagnosticsTag,
} from './scenarioModel'
import type {
  ScenarioFile, ScriptVersion, ThreadGroup, ScriptNode, JmxProp, JmxNode, DomainBinding, CsvDataSet,
  Variable, ResultSink, EngineConfig, AdvancedResponse, Diagnostic, DebugSampler, DebugError, DebugRun,
  CheckItem, CatalogItem, PressureRow, EditorTreeNode,
} from './scenarioModel'

export default function PerfScenarioEditor({ http, hasPermission, navigate, params: routeParams, scenarioId: scenarioIdProp, onBack }:
  PluginPageProps & { scenarioId?: number; onBack?: () => void }) {
  // 场景 id：在「场景与编排」容器里由 props 传入；独立整页时取路由参数
  const scenarioId = scenarioIdProp ?? Number(routeParams.id)
  const goBack = onBack ?? (() => navigate('/perf'))
  const canManage = hasPermission('scenario:manage')
  const [name, setName] = useState('')
  const [description, setDescription] = useState('')
  const [content, setContent] = useState('')
  /** S-103：是否有**未保存**的脚本改动（后端有工作副本） */
  const [dirty, setDirty] = useState(false)
  const [pressures, setPressures] = useState<PressureRow[]>([])
  /** 场景级运行配置：资源池（工作 B）。「顺序执行场景」由 runForm 的 parallel 字段承载。 */
  const [runConfig, setRunConfig] = useState<{ pool: string | null; poolId: number | null }>(
    { pool: null, poolId: null })
  const adv = useAdvancedConfig()
  const { settings, setSettings, domains, setDomains, csvDataSets, setCsvDataSets, variables, setVariables, resultSink, setResultSink, engine, setEngine, csvOf, updateCsv, addDomain, updateDomain, addVariable, updateVariable, removeVariable } = adv
  /** 监听器白名单（工作空间级设置，存基础配置；解析脚本时按它收敛监听器） */
  const [listenerWhitelist, setListenerWhitelist] = useState('')
  const [defaultWhitelist, setDefaultWhitelist] = useState('')
  /** 执行引擎版本**建议清单**（下拉候选；来自 perf-settings → 基础配置；场景仍可自由填） */
  const [jmeterVersions, setJmeterVersions] = useState<string[]>([])
  const [jdkVersions, setJdkVersions] = useState<string[]>([])
  /** 压测引擎（S-64）：引擎 id——保存时原样回传；**脚本格式 / 语言从引擎清单派生** */
  const [engineId, setEngineId] = useState('jmeter')
  /** 引擎清单（数据驱动 `perf.engines`）：id → {name, scriptFormat, language, ext, advanced} */
  const [engines, setEngines] = useState<EngineMeta[]>([])
  // S-290 P1：元件描述符覆盖（sys_config perf.elementDescriptors，类型 → Def）——查看器优先按它渲染
  const [descriptorOverrides, setDescriptorOverrides] = useState<Record<string, unknown>>({})
  /**
   * **已登记的引擎安装包**（S-222）：下拉的**首选来源**。
   *
   * <p>此前只有 `perf.engine.jmeter.versions` 那个「建议清单」（一串目录名文本），
   * 与真实上传的包**零关联**——填错了平台不报错，跑到执行机才炸「版本目录不存在」。
   * 现在优先列**真登记过的包**（选了它 → 服务端回填目录名），自由填仍保留。</p>
   */
  const [enginePacks, setEnginePacks] = useState<{ id: number; engineCode: string; version: string }[]>([])
  /** `.jmx` 元件树：线程组类型（ThreadGroup / ConcurrencyThreadGroup…）从它取 */
  const [scriptTree, setScriptTree] = useState<ScriptNode[]>([])
  const [loading, setLoading] = useState(false)
  const [busy, setBusy] = useState(false)
  const [runForm] = Form.useForm()

  const base = `/api/v1/scenarios/${scenarioId}`
  const tu = useTestUnits({ http, base, setBusy })
  const { groups, setGroups, addTestUnit, updateTestUnit, renameTestUnit, removeTestUnit } = tu

  const load = useCallback(async () => {
    if (!Number.isFinite(scenarioId)) {
      return
    }
    setLoading(true)
    try {
      const [detail, fileRows, scriptRow, versionRows, groupRows, pressureRows, advanced, treeRows, perfSettings] =
        await Promise.all([
          http.get<{ name?: string; description?: string; engine?: string }>(base),
          http.get<ScenarioFile[]>(`${base}/files`).catch(() => []),
          http.get<{ content: string | null; draft?: boolean }>(`${base}/script`).catch(() => ({ content: null, draft: false })),
          http.get<ScriptVersion[]>(`${base}/script/versions`).catch(() => []),
          http.get<ThreadGroup[]>(`${base}/thread-groups`).catch(() => []),
          http.get<PressureRow[]>(`${base}/group-pressures`).catch(() => []),
          http.get<AdvancedResponse>(`${base}/advanced`).catch(() => ({} as AdvancedResponse)),
          http.get<ScriptNode[]>(`${base}/script-tree`).catch(() => []),
          http.get<{ listenerWhitelist: string; defaultListenerWhitelist: string; jmeterVersions: string; jdkVersions: string; elementDescriptorOverrides?: Record<string, unknown> }>('/api/v1/perf-settings')
            .catch(() => ({ listenerWhitelist: '', defaultListenerWhitelist: '', jmeterVersions: '', jdkVersions: '', elementDescriptorOverrides: {} })),
        ])
      setName(detail?.name ?? '')
      setDescription(detail?.description ?? '')
      setEngineId(detail?.engine ?? 'jmeter')
      // S-290 P1：元件描述符覆盖（管理员在 sys_config 里为新插件元件写的描述符）
      setDescriptorOverrides((perfSettings as { elementDescriptorOverrides?: Record<string, unknown> })?.elementDescriptorOverrides ?? {})
      setFiles((fileRows as ScenarioFile[]) ?? [])
      setContent((scriptRow as { content: string | null })?.content ?? '')
      setDirty(!!(scriptRow as { draft?: boolean })?.draft)
      setVersions((versionRows as ScriptVersion[]) ?? [])
      setGroups((groupRows as ThreadGroup[]) ?? [])
      setPressures((pressureRows as PressureRow[]) ?? [])
      // 场景级运行配置（资源池）
      http
        .get<{ pool?: string | null; poolId?: number | null }>(`${base}/run-config`)
        .then((cfg) => setRunConfig({ pool: cfg?.pool ?? null, poolId: cfg?.poolId ?? null }))
        .catch(() => undefined)
      const advancedData = advanced as AdvancedResponse
      setSettings(advancedData.settings ?? {})
      setDomains(advancedData.domains ?? [])
      setCsvDataSets(advancedData.csvDataSets ?? [])
      setVariables({
        ENV: advancedData.variables?.ENV ?? [],
        JMETER: advancedData.variables?.JMETER ?? [],
        SYSTEM: advancedData.variables?.SYSTEM ?? [],
      })
      setResultSink({ ...DEFAULT_RESULT_SINK, ...(advancedData.resultSink ?? {}) })
      setEngine({ ...DEFAULT_ENGINE, ...(advancedData.engine ?? {}) })
      // script-tree 实测契约=**裸数组**（JmxElements.tree 返回 List；容器已验）。
      // 兼容取值：若后端将来包成 {nodes:[…]}（rust 分支形态）也能取——两种形态都不崩（S-32/P-16）。
      setScriptTree(treeRowsAsNodes(treeRows))
      setListenerWhitelist((perfSettings as { listenerWhitelist: string })?.listenerWhitelist ?? '')
      setDefaultWhitelist((perfSettings as { defaultListenerWhitelist: string })?.defaultListenerWhitelist ?? '')
      const splitVersions = (value?: string) => (value ?? '').split(',').map((item) => item.trim()).filter(Boolean)
      setJmeterVersions(splitVersions((perfSettings as { jmeterVersions?: string }).jmeterVersions))
      setJdkVersions(splitVersions((perfSettings as { jdkVersions?: string }).jdkVersions))
      setEngines((perfSettings as { engines?: EngineMeta[] })?.engines ?? [])
      // **已登记的安装包**（S-222）：平台级接口，与项目无关，故不带项目前缀。
      // 取不到就空着（下拉回落「建议清单」）——不让这一项失败拖垮整个编辑器的加载。
      http.get<{ id: number; engineCode: string; version: string }[]>('/api/v1/perf-engines')
        .then((packs) => setEnginePacks(packs ?? []))
        .catch(() => undefined)
    } finally {
      setLoading(false)
    }
  }, [http, scenarioId, base])

  useEffect(() => { void load() }, [load])

  /** 引擎元信息 + 派生**脚本格式**（S-64：编辑器 / 高级配置按引擎分发；认不出按 jmx）。
   *  S-217Ⓑ：脚本文件的上传 kind / accept / 列表过滤也由它驱动（scriptKindFor）——须先于 useScenarioFiles 求值。 */
  const engineMeta = engines.find((e) => e.id === engineId)
  const scriptFormat = engineMeta?.scriptFormat ?? 'jmx'
  const sf = useScenarioFiles({ http, base, setBusy, load, parseJmx, content, saveScriptContent, scriptFormat })
  const { files, setFiles, versions, setVersions, currentScript, resourceFiles, activeVersion,
    openJmxPicker, openPicker, openTextEditor, downloadFile, disableFile, removeFile, activateScriptVersion, setJmxPickerOpen,
    saveScriptWithNote, saveScriptAs, renameScriptFile } = sf
  const ed = useScriptEditor({ http, base, canManage, load, scriptTree })
  const { openScriptEditor, openChecklist, checkBusy, palette } = ed



  /**
   * **保存 / 重解析 / 回滚版本之后**：只刷新「跟着脚本走」的那几样（正文 / 版本链 / 线程组 / 元件树）。
   *
   * <p>为什么不直接再 `load()` 一遍：`load()` 是 **12 个请求**（详情、文件、脚本、版本、线程组、
   * 组压力、高级配置、元件树、perf 设置、运行配置、项目池、全局池）。而存一版脚本只改动其中四样——
   * 详情 / 高级配置 / 池 / perf 设置都不会因为存了脚本而变。原先每次保存都打满 12 个读请求，
   * 在「2000+ 系统、上万并发用户」的体量下是白扔的负载，也是保存按钮慢的一大半。</p>
   */
  const reloadScriptSide = useCallback(async () => {
    if (!Number.isFinite(scenarioId)) {
      return
    }
    const [scriptRow, versionRows, groupRows, treeRows] = await Promise.all([
      http.get<{ content: string | null; draft?: boolean }>(`${base}/script`).catch(() => ({ content: null, draft: false })),
      http.get<ScriptVersion[]>(`${base}/script/versions`).catch(() => []),
      http.get<ThreadGroup[]>(`${base}/thread-groups`).catch(() => []),
      http.get<ScriptNode[]>(`${base}/script-tree`).catch(() => []),
    ])
    const text = scriptRow?.content ?? ''
    setContent(text)
    setDirty(!!scriptRow?.draft)
    setVersions(versionRows ?? [])
    setGroups(groupRows ?? [])
    // 同上：裸数组直用，兼容 {nodes:[…]} 形态（S-32 两处之二）。
    setScriptTree(treeRowsAsNodes(treeRows))
  }, [http, scenarioId, base])


  /** 引擎清单的识别用视图（S-187：引擎由脚本内容识别，见 ScriptDetect） */
  const engineList = engines as EngineMeta[]
  /** **高级配置能力码**（S-108；S-234 P4 场景可覆盖）——推导见 {@link useCapabilitySet}。 */
  const caps = useCapabilitySet(engineMeta?.advanced, settings?.capOverrides)
  /** 「能力块覆盖」的 props（组装在组件侧，调用方只给这几样——本页已 2800+ 行）。 */
  const capOverrideCtx = {
    engineCaps: engineMeta?.advanced ?? [],
    overrides: settings?.capOverrides ?? [],
    canManage,
    onChange: (next: string[]) => setSettings((prev) => ({ ...prev, capOverrides: next })),
  }
  const hasCap = (code: string) => caps.has(code)















  /** 保存监听器白名单（工作空间级；下次解析脚本生效） */
  async function saveWhitelist() {
    try {
      await http.put('/api/v1/perf-settings', { listenerWhitelist })
      message.success('监听器白名单已保存（下次解析脚本生效）')
    } catch (cause) {
      showError(cause)
    }
  }










  /**
   * 解析脚本（**加载/保存脚本时自动调用**，界面上没有单独的「解析脚本」按钮）。
   *
   * <p>解析时后端会**自动格式化监听器**（白名单以外的移除、缺「查看结果树」就补一个），
   * 这里把改了什么提示出来——不提示的话用户会以为脚本被谁改了。</p>
   */
  async function parseJmx(): Promise<void> {
    setBusy(true)
    try {
      const result = await http.post<{
        groups?: ThreadGroup[]
        removedListeners?: string[]
        addedViewResultsTree?: boolean
      }>(`${base}/parse-jmx`, {})
      const removed = result?.removedListeners ?? []
      const added = result?.addedViewResultsTree === true
      if (removed.length > 0 || added) {
        message.info(`已自动格式化监听器：${removed.length > 0 ? `移除 ${removed.join('、')}` : ''}`
          + `${removed.length > 0 && added ? '；' : ''}${added ? '补上「查看结果树」' : ''}`)
      } else {
        message.success('已解析：测试单元已更新')
      }
      // 只刷新跟着脚本走的那几样，别整页重拉（见 reloadScriptSide 的注释）
      await reloadScriptSide()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  /** 「保存」：脚本正文写**工作副本** → **提交成一版**（S-103：编辑不产生版本，点保存才产生）；`note` 是版本注释 */
  async function saveScriptContent(note = '编辑保存'): Promise<void> {
    if (!content.trim()) {
      message.warning('脚本内容不能为空')
      return
    }
    // S-187：引擎由内容识别，不在新建时手选。**从编辑器顶栏直接存脚本**（不经 saveAll）时，
    // 这里补一次识别——与 saveAll 里的识别同源，副作用幂等（engineId 相同则不动）。
    const detected = detectEngine(content, engineList)
    if (detected.engineId && detected.engineId !== engineId) {
      try {
        await http.put(base, { name, description, engine: detected.engineId })
        setEngineId(detected.engineId)
        message.info(`脚本引擎已按内容识别为「${engineList.find((e) => String(e.id) === detected.engineId)?.name ?? detected.engineId}」（${detected.reason}）`)
      } catch (cause) {
        showError(cause)
        return
      }
    }
    // S-103：正文写工作副本 → 提交成一版（点「保存」才产生版本）
    await http.put(`${base}/script`, { content, note })
    const committed = await http.post<{ committed: boolean; version: number }>(`${base}/script/commit`, { note })
    setDirty(false)
    message.success(committed?.committed ? `脚本已保存为 v${committed.version}` : '没有需要保存的改动')
    // 脚本变了线程组就是旧的——保存后自动重解析（用户不必再去点按钮）
    await parseJmx()
  }


  /** 顶部「保存」：场景信息 + 压力配置 + 高级配置 + 脚本内容（有变化时）一起存 */
  async function saveAll() {
    setBusy(true)
    try {
      // S-187：**先识别引擎**再写回——否则下面那句会把**旧的** engineId 先落库，
      // 与 saveScriptContent 里的识别更新相互覆盖（竞态）。
      const detected = detectEngine(content, engineList)
      const effectiveEngine = detected.engineId ?? engineId
      if (detected.engineId && detected.engineId !== engineId) {
        setEngineId(detected.engineId)
        message.info(`脚本引擎已按内容识别为「${engineList.find((e) => String(e.id) === detected.engineId)?.name ?? detected.engineId}」（${detected.reason}）`)
      }
      // 四份配置**互不依赖**，并发提交——原先一条条 `await`，把四次网络往返串起来，
      // 每用户每次保存白付三倍 RTT（这也是「保存慢」的一半）。脚本正文单独走：
      // 它要顺带重解析线程组（见 saveScriptContent）。
      await Promise.all([
        http.put(base, { name, description, engine: effectiveEngine }),
        http.put(`${base}/group-pressures`, { items: pressures }),
        http.put(`${base}/run-config`, runConfig),
        // **高级配置里的 `engine` 是「版本选择」**（EngineConfig：JMeter / JDK 目录名 + pack 引用），
        // **不是**脚本引擎 id——后者走上面那行 `http.put(base, { engine: effectiveEngine })`。
        //
        // ⚠️ 此前这里传的是 `effectiveEngine`（引擎 id 字符串）→ 后端 `mapOf(字符串)` 得空 Map
        // → **JMeter / JDK 版本选择从来就存不进去**（存进去的是空，界面上的选择一存就丢）。
        // S-222 顺手修掉：传 `engine` state。
        http.put(`${base}/advanced`, { settings, domains, csvDataSets, variables, resultSink, engine }),
      ])
      await saveScriptContent()
      message.success('已保存')
      // 不再 `await load()`：那是 12 个读请求的全量重拉，而这四份改动本来就在本地 state 里、
      // 存完即一致；脚本那侧由 saveScriptContent → parseJmx → reloadScriptSide 刷新过了。
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }


  return (
    <Card loading={loading && !name}>
      {/* 顶部：测试名称 + 版本 + 保存/保存并执行/取消 + SCHEDULER */}
      <Space wrap size={12} style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 12 }}>
        <Space wrap size={8}>
          <Button type="text" icon={<ArrowLeftOutlined />} onClick={() => goBack()}>返回</Button>
          <Typography.Text>测试名称</Typography.Text>
          <ConceptHint topic="spec-performance.editor" />
          <Input
            value={name}
            onChange={(event) => setName(event.target.value)}
            showCount
            maxLength={255}
            disabled={!canManage}
            style={{ width: 280 }}
            placeholder="请输入场景名称"
          />
          {activeVersion !== undefined && (() => {
            const current = versions.find((item) => item.version === activeVersion)
            // 版本带**时间戳**（该版本的创建时间）
            return <Tag>版本: v{activeVersion}{current?.createTime ? ` · ${current.createTime}` : ''}</Tag>
          })()}
          {dirty && <Tag color="orange">未保存</Tag>}
          {canManage && (
            <Space size={4}>
              <Button onClick={() => void saveAll()} loading={busy}>保存</Button>
              <Button onClick={() => goBack()}>取消</Button>
            </Space>
          )}
        </Space>
      </Space>

      <Tabs
        items={[
          {
            key: 'scene',
            label: '脚本管理',
            children: (
              <SceneTab
                sf={sf} scriptFormat={scriptFormat} engineId={engineId} engineMeta={engineMeta}
                content={content} setContent={setContent} scenarioId={scenarioId} palette={palette}
                busy={busy} canManage={canManage} groups={groups}
                addTestUnit={addTestUnit} renameTestUnit={renameTestUnit} updateTestUnit={updateTestUnit} removeTestUnit={removeTestUnit}
                openScriptEditor={openScriptEditor} openChecklist={openChecklist} checkBusy={checkBusy}
                csvOf={csvOf} updateCsv={updateCsv}
              />
            ),
          },
          {
            key: 'advanced',
            label: '高级配置',
            children: (
              <AdvancedTab
                advanced={adv}
                http={http}
                scenarioId={scenarioId}
                resourceFiles={resourceFiles}
                canManage={canManage}
                engineId={engineId}
                engineMeta={engineMeta}
                caps={caps}
                capOverrideCtx={capOverrideCtx}
                listenerWhitelist={listenerWhitelist}
                defaultWhitelist={defaultWhitelist}
                setListenerWhitelist={setListenerWhitelist}
                saveWhitelist={saveWhitelist}
                enginePacks={enginePacks}
                jmeterVersions={jmeterVersions}
                jdkVersions={jdkVersions}
              />
            ),
          },
        ]}
      />



      {/* 「查看脚本」= JMeter 风格的脚本视图：左元件树、右元件面板（1:1 照 JMeter 排版），改完存成新版本脚本。
          校验结果收进标题栏的一个标签（点开看明细），**不再铺一排 Alert 横条**；动作按钮放到底部。 */}
      <ScenarioFilePickers sf={sf} busy={busy} canManage={canManage} scriptFormat={scriptFormat} engineExt={engineMeta?.ext} />

      <ScriptEditorModal ed={ed} versions={versions} activeVersion={activeVersion} currentScript={currentScript}
        canManage={canManage} setJmxPickerOpen={setJmxPickerOpen}
        saveScriptWithNote={saveScriptWithNote} saveScriptAs={saveScriptAs} renameScriptFile={renameScriptFile}
        descriptorOverrides={descriptorOverrides} />



    </Card>
  )
}
