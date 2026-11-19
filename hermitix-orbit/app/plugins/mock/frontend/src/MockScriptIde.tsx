import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import {
  Button, Divider, Drawer, Dropdown, Empty, Form, Input, InputNumber, Modal, Popconfirm, Select,
  Space, Switch, Table, Tag, Tooltip, Tree, Typography, message, theme,
} from 'antd'
import {
  ApartmentOutlined, ArrowLeftOutlined, CopyOutlined, DeleteOutlined, EditOutlined, FileTextOutlined,
  FolderOpenOutlined, MoreOutlined, PlusOutlined, PoweroffOutlined, ReloadOutlined, SaveOutlined,
  SettingOutlined,
} from '@ant-design/icons'
import type { MenuProps, TreeDataNode } from 'antd'
import { CodeEditor, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import {
  BUILTIN_DEPLOY, BUILTIN_STOP,
  deployInstance, dispatchInstance, packAndDownload, stopInstance, writeStatus,
} from './mockOps'
import type { MockInstanceLite } from './mockOps'
import { mockRuntimes, useRuntimeFiles } from './mockRuntimes'
import MockInstanceForm, { DEPLOY_FORMS, instancePayload } from './MockInstanceForm'
import MockInstanceWizard from './MockInstanceWizard'
import type { EnvPool, MockInstanceRow, OpsNode } from './MockInstanceForm'
import MockInstanceStatus from './MockInstanceStatus'
import MockEnvPoolDrawer from './MockEnvPoolDrawer'
import { listRows } from './listRows'
import {
  metaText, parseMeta, SCRIPT_SKELETON, RUNTIME_LINE_HINT, TXN_LINE_HINT,
} from './ideTypes'
import type { IdeContextMenu, MockRuleRow, TxnTreeNode, VFile } from './ideTypes'

/**
 * 挡板脚本 IDE（路由 `/mock/ide`，S-93c 定稿方向）：**类 VS Code 的脚本工作台**。
 *
 * <p>左侧交易树（实例 → 交易 → 两个虚拟文件：`transaction.yaml` 声明 + `main.groovy` 脚本），
 * 右侧多标签编辑器，顶栏动作（新建交易 / 保存 / 部署 / 下发 / 打包），底部状态栏。
 * 保存即写回平台（脚本进 `script_body`、声明写回 method/path/enabled/order），
 * 「下发」把整组规则打包投放到实例 `scripts/httpServer/`（disguiser 5s 热加载）。</p>
 *
 * <p>不做 AI 辅助（用户 2026-10-26 明确：不是 AI 写代码，要的是 IDE 体验）；编辑器用
 * **Monaco**（VS Code 编辑器本体，用户批准引入）——worker 本地打包、零外链；
 * 脚本按 groovy 用 java 着色、声明用 yaml（`language` 随文件类型传）。</p>
 */
export default function MockScriptIde({ http, hasPermission, navigate, params }: PluginPageProps) {
  const canManage = hasPermission('mock:manage')
  /** 平台主题令牌——壳的配色全从这里取，不写死（S-171） */
  const { token } = theme.useToken()

  /**
   * **按 id 直达**（S-225）：路径 `/mock/ide/:id` ⇒ 直接编辑这一个挡板。
   *
   * <p>为什么要有：从挡板管理列表页点进来时，**上下文已经确定了**（就是那一个挡板）——
   * 再让用户在一个下拉里「重新选一次同一个」是重复选择（也是旧工作台的老毛病）。</p>
   *
   * <p>没有 id 时（`/mock/ide`）⇒ 回落到实例下拉（兼容旧深链）。</p>
   */
  const routeInstanceId = params?.id ? Number(params.id) : null

  const [instances, setInstances] = useState<MockInstanceLite[]>([])
  const [instanceId, setInstanceId] = useState<number | null>(routeInstanceId)
  const [rules, setRules] = useState<MockRuleRow[]>([])
  const [open, setOpen] = useState<VFile[]>([])
  const [activeKey, setActiveKey] = useState<string | null>(null)
  /** 未保存内容：fileKey → 文本（缺省表示与库里一致） */
  const [drafts, setDrafts] = useState<Record<string, string>>({})
  const [busy, setBusy] = useState(false)
  const [status, setStatus] = useState('就绪')

  /**
   * 树的展开集合（S-172）。antd `Tree` 受控：`txn-<id>` 是交易节点，叶子是两个虚拟文件。
   * 换实例时全部展开——不然新实例的交易全是收着的，像没东西。
   */
  const [expandedKeys, setExpandedKeys] = useState<string[]>([])

  /**
   * 交易弹窗（新建 / 重命名二合一）。**替换掉原先的 `window.prompt`**——原生弹窗
   * 与平台「Modal」的既有风格不一致（S-172）。
   */
  const [txnModal, setTxnModal] = useState<
    { mode: 'create' | 'rename'; rule?: MockRuleRow; value: string } | null>(null)
  const [txnSaving, setTxnSaving] = useState(false)
  /** 待删除的交易——用受控 Modal 确认（**不用 `window.confirm`**，S-172）。 */
  const [deleteTarget, setDeleteTarget] = useState<MockRuleRow | null>(null)
  /**
   * 实例管理：实例的增删改在 IDE 里做（S-178 搬进来；S-191 后 IDE 是**唯一**的挡板页面）。
   * **表单用共用件** `MockInstanceForm`（三条规则：外部登记豁免机器必填 / 选池后机器限池成员 /
   * 选池后形态跟池走），不抄第二份。
   */
  const [instanceForm] = Form.useForm()
  const [instanceModal, setInstanceModal] = useState<
    { mode: 'create' } | { mode: 'rename'; row: MockInstanceRow } | null>(null)
  const [instanceSaving, setInstanceSaving] = useState(false)
  const [instanceDelete, setInstanceDelete] = useState<MockInstanceRow | null>(null)

  /**
   * **环境池**（S-191：从原「挡板工具」工作台搬进 IDE）——池治理部署目标（S-94/S-97）。
   * 低频配置，收在抽屉里。
   */
  const [nodes, setNodes] = useState<OpsNode[]>([])
  const [pools, setPools] = useState<EnvPool[]>([])
  const [poolDrawer, setPoolDrawer] = useState(false)
  const [poolOpen, setPoolOpen] = useState(false)
  const [editingPool, setEditingPool] = useState<EnvPool | null>(null)
  const [poolSaving, setPoolSaving] = useState(false)
  const [poolForm] = Form.useForm()

  /**
   * **规则属性**（S-191：从原工作台搬进 IDE）——编辑**配置模式**规则的响应字段
   * （状态码 / 响应头 / 响应体 / 延时）与脚本⇄配置模式开关。脚本正文仍在 `main.groovy` 里编辑。
   */
  const [rulePropsOpen, setRulePropsOpen] = useState(false)
  const [rulePropsTarget, setRulePropsTarget] = useState<MockRuleRow | null>(null)
  const [rulePropsSaving, setRulePropsSaving] = useState(false)
  const [ruleForm] = Form.useForm()

  // S-298：三只弹窗的表单填充统一在**打开后**执行（useEffect 时序）——destroyOnHidden 下
  // 「先 setFieldsValue 再开弹窗」打的是未连接的 form 实例（antd 报警，值虽不丢但语义不对）。
  useEffect(() => {
    if (!poolOpen) return
    if (editingPool) {
      poolForm.setFieldsValue({ ...editingPool, nodeIds: editingPool.nodeIds ?? [] })
    } else {
      poolForm.resetFields()
    }
  }, [poolOpen, editingPool])

  useEffect(() => {
    if (!rulePropsOpen || !rulePropsTarget) return
    ruleForm.setFieldsValue({ ...rulePropsTarget, scriptMode: rulePropsTarget.scriptMode === 1 })
  }, [rulePropsOpen, rulePropsTarget])

  const active = useMemo(() => open.find((file) => file.key === activeKey) ?? null, [open, activeKey])
  const activeRule = useMemo(
    () => (active ? rules.find((rule) => rule.id === active.txnId) ?? null : null),
    [active, rules],
  )
  const instance = useMemo(
    () => instances.find((row) => row.id === instanceId) ?? null,
    [instances, instanceId],
  )

  useEffect(() => {
    if (!instanceModal) return
    if (instanceModal.mode === 'rename' && instance) {
      instanceForm.setFieldsValue(instance)
    } else {
      instanceForm.resetFields()
    }
  }, [instanceModal, instance])

  /**
   * **当前运行时的虚拟文件名**（S-234 P3）：按 kind 取（meta / script）。
   *
   * <p>此前写死 `transaction.yaml` / `main.groovy`——那是 **disguiser 实现的约定**，
   * 换个实现（OpenResty + Lua ⇒ `nginx.conf` / `handler.lua`）就得改代码。
   * 现在文件名由 {@code mock_runtime.files} 给 ⇒ 换实现 = 换一行数据。</p>
   */
  const runtimeFiles = useRuntimeFiles(http, instance?.runtimeCode)

  const fileText = useCallback((file: VFile, rule: MockRuleRow): string => {
    // **声明里的 `main:` 指向当前运行时的脚本文件**（S-234 P3）——此前写死 main.groovy。
    if (file.kind === 'meta') return metaText(rule, runtimeFiles.script)
    return rule.scriptMode === 1 && rule.scriptBody ? rule.scriptBody : SCRIPT_SKELETON
  }, [runtimeFiles.script])

  const loadInstances = useCallback(async () => {
    // 列表形状有两种（裸数组 / {list,total}）——用共用的取法，两种都认（S-225）
    const data = await http.get<unknown>('/api/v1/mock-instances').catch(() => [])
    const rows = listRows<MockInstanceLite>(data)
    setInstances(rows)
    return rows
  }, [http])

  /** 环境池抽屉的数据源：运维中心机器（池成员候选）+ 已有池 */
  const loadNodesAndPools = useCallback(async () => {
    setNodes((await http.get<OpsNode[]>('/api/v1/ops/nodes').catch(() => [])) ?? [])
    // P5/S-215 池合并：环境池在 ops_pool（MOCK 域）；无 ops:view 的用户拿到空列表（池选填，可后补）
    setPools((await http.get<EnvPool[]>('/api/v1/ops/pools?domain=MOCK').catch(() => [])) ?? [])
  }, [http])

  useEffect(() => { void loadNodesAndPools() }, [loadNodesAndPools])

  /**
   * 加载交易规则。
   *
   * @param id 实例 id
   * @param resetExpansion **是否重置展开态**（S-236）。
   *
   * <p><b>为什么要有这个参数</b>：此前 `loadRules` **无条件** `setExpandedKeys(rows.map(...))`
   * （默认全展开），而保存 / 下发 / 复制 / 启停**全都走 loadRules** ⇒
   * 用户手动收起的节点在**每次保存后重新弹开**——「保存」本该只改内容，不该动布局。</p>
   *
   * <p><b>现在的口径</b>：展开态**只由用户的展开/收起动作改**；
   * 重新加载规则时**原样保留**。只有**换实例**（上下文整个变了）才重置，
   * 且按用户要求**默认收起**——树里一眼能看到有哪些交易，而不是一堆展开的脚本文件。</p>
   */
  const loadRules = useCallback(async (id: number, resetExpansion = false) => {
    const rows = (await http.get<MockRuleRow[]>(`/api/v1/mock-instances/${id}/rules`).catch(() => [])) ?? []
    setRules(rows)
    setDrafts({})
    if (resetExpansion) {
      // **默认收起**（S-236）：不预展开任何交易——树是「有哪些交易」的索引，
      // 展开才看得到里面的脚本文件。默认全展开会让长交易列表变成一堵墙。
      setExpandedKeys([])
    }
    return rows
  }, [http])

  // 进门：选中 URL 指定的实例（或第一个），加载其交易；`?rule=` 指定时顺手打开该交易的脚本。
  // 注：`params` 只含路由参数（如 /mock/ide/:id），查询串要自己从 location.search 读。
  //
  // **实例 id 的来源优先级**（S-225）：① 路由参数 `/mock/ide/:id`（新路径，从列表页点进来）
  // ② 查询串 `?instance=`（旧深链兼容）③ 第一个实例（没有上下文时的兜底）。
  useEffect(() => {
    const query = new URLSearchParams(window.location.search)
    void (async () => {
      const rows = await loadInstances()
      if (!rows.length) return
      const wantedInstance = routeInstanceId ?? Number(query.get('instance'))
      const chosen = rows.find((row) => row.id === wantedInstance) ?? rows[0]
      setInstanceId(chosen.id)
      const loaded = await loadRules(chosen.id)
      const wantedRule = Number(query.get('rule'))
      const rule = loaded.find((row) => row.id === wantedRule)
      if (rule) {
        setOpen([{ key: `${rule.id}-script`, txnId: rule.id, txnName: rule.name || `交易${rule.id}`, kind: 'script', label: runtimeFiles.script }])
        setActiveKey(`${rule.id}-script`)
        // **深链指定了交易 ⇒ 把那个交易展开**（S-236）：树默认收起，
        // 但「打开了这个交易的文件」却看不到它在树里的位置 ⇒ 用户以为走错了地方。
        setExpandedKeys((prev) => (prev.includes(`txn-${rule.id}`) ? prev : [...prev, `txn-${rule.id}`]))
      }
    })()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  function openFile(file: VFile) {
    setOpen((prev) => (prev.some((item) => item.key === file.key) ? prev : [...prev, file]))
    setActiveKey(file.key)
    setSelected({ kind: 'file', file })
  }

  const closeRef = useRef<(key: string) => void>(() => {})
  function closeFile(key: string) {
    setOpen((prev) => {
      const next = prev.filter((file) => file.key !== key)
      if (activeKey === key) setActiveKey(next.length ? next[next.length - 1].key : null)
      return next
    })
    setDrafts((prev) => {
      const next = { ...prev }
      delete next[key]
      return next
    })
  }
  closeRef.current = closeFile

  const dirty = active ? drafts[active.key] !== undefined : false

  /** 保存当前文件：脚本 → scriptMode=1 + scriptBody；声明 → method/path/enabled/order。 */
  const saveActive = useCallback(async () => {
    if (!active || !activeRule || !instanceId) return
    const text = drafts[active.key]
    if (text === undefined) return
    setBusy(true)
    setStatus('保存中…')
    try {
      const payload: Record<string, unknown> = {
        name: activeRule.name, method: activeRule.method, path: activeRule.path,
        respStatus: activeRule.respStatus, respHeaders: activeRule.respHeaders,
        respBody: activeRule.respBody, delayMs: activeRule.delayMs,
        enabled: activeRule.enabled === 1, orderIndex: activeRule.orderIndex,
        scriptMode: activeRule.scriptMode ?? 0, scriptBody: activeRule.scriptBody ?? '',
      }
      if (active.kind === 'script') {
        payload.scriptMode = 1
        payload.scriptBody = text
      } else {
        Object.assign(payload, parseMeta(text))
        if (payload.enabled !== undefined) payload.enabled = Boolean(payload.enabled)
        if (payload.order !== undefined) payload.orderIndex = payload.order
        delete payload.order
      }
      await http.put(`/api/v1/mock-instances/${instanceId}/rules/${activeRule.id}`, payload)
      await loadRules(instanceId)
      setStatus(`已保存 ${active.txnName}/${active.label}`)
      message.success('已保存')
    } catch (cause) {
      setStatus('保存失败')
      showError(cause)
    } finally {
      setBusy(false)
    }
  }, [active, activeRule, drafts, http, instanceId, loadRules])

  // Ctrl/Cmd+S 保存（IDE 肌肉记忆）
  const saveRef = useRef(saveActive)
  saveRef.current = saveActive
  const renameRef = useRef<(rule: MockRuleRow) => void>(() => {})
  // 快捷键要按「当前选中的对象」行事——交易 / 文件 / 都没有时按编辑器。
  // 下面三个 ref 在对应函数定义处赋值（见文件后半的 openRenameTxn / closeFile），
  // 这样这里的 effect 不用把它们列进依赖，也不受定义顺序影响。
  const [selected, setSelected] = useState<
    { kind: 'txn'; rule: MockRuleRow } | { kind: 'file'; file: VFile } | null
  >(null)
  const selectedRef = useRef(selected)
  selectedRef.current = selected
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      // 中文输入法合成期的 keydown 可能**缺 key 字段**（`undefined`）——
      // 全局键盘监听一律兜底，否则一敲中文就抛 Cannot read properties of undefined。
      // （MenuSearch 上踩过一次，见 MEMORY）
      const key = event.key ?? ''
      if ((event.ctrlKey || event.metaKey) && key.toLowerCase() === 's') {
        event.preventDefault()
        void saveRef.current()
        return
      }
      // 下面几个只在 IDE 自己有焦点时生效——别和宿主的全局快捷键抢，
      // 也别在用户往输入框打字时偷走按键
      const target = event.target as HTMLElement | null
      if (target && (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA' || target.isContentEditable)) {
        return
      }
      const sel = selectedRef.current
      if (key === 'F2' && sel?.kind === 'txn') {
        event.preventDefault()
        renameRef.current(sel.rule)
      } else if (key === 'Delete' && sel?.kind === 'txn') {
        event.preventDefault()
        setDeleteTarget(sel.rule)
      } else if ((event.ctrlKey || event.metaKey) && key.toLowerCase() === 'w' && sel?.kind === 'file') {
        event.preventDefault()
        closeRef.current(sel.file.key)
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [])

  // ---------- 交易（树节点）操作（S-172）----------

  /** 新建：开弹窗（**不再用 `window.prompt`**——原生弹窗与平台风格不一致）。 */
  function openCreateTxn() {
    if (!instanceId) return
    setTxnModal({ mode: 'create', value: `交易${rules.length + 1}` })
  }

  /** 重命名：开弹窗，预填当前名。同时挂到 ref——快捷键 F2 走它（避免 effect 依赖函数定义顺序）。 */
  const openRenameTxn = (rule: MockRuleRow) => {
    setTxnModal({ mode: 'rename', rule, value: rule.name || `交易${rule.id}` })
  }
  renameRef.current = openRenameTxn

  /** 提交新建 / 重命名（后端同一个 rules CRUD）。 */
  async function submitTxnModal() {
    if (!instanceId || !txnModal) return
    const name = txnModal.value.trim()
    if (!name) {
      message.warning('交易名不能为空')
      return
    }
    setTxnSaving(true)
    try {
      if (txnModal.mode === 'rename' && txnModal.rule) {
        // 整体替换：把原行带上，只换 name（其余字段原样，避免把没编辑的字段清掉）
        await http.put(`/api/v1/mock-instances/${instanceId}/rules/${txnModal.rule.id}`,
          { ...txnModal.rule, name })
        const loaded = await loadRules(instanceId)
        // 打开着的该交易文件：标签上的旧名要跟着改
        const renamed = loaded.find((row) => row.id === txnModal.rule!.id)
        if (renamed) {
          setOpen((prev) => prev.map((file) => (file.txnId === renamed.id ? { ...file, txnName: name } : file)))
        }
        message.success(`已重命名为 ${name}`)
      } else {
        const created = await http.post<{ id: number }>(`/api/v1/mock-instances/${instanceId}/rules`, {
          name, method: 'GET', path: `/api/${name}`, scriptMode: 1, scriptBody: SCRIPT_SKELETON, enabled: 1,
        })
        const loaded = await loadRules(instanceId)
        const rule = loaded.find((row) => row.id === created.id)
        if (rule) {
          openFile({ key: `${rule.id}-script`, txnId: rule.id, txnName: name, kind: 'script', label: runtimeFiles.script })
        }
        message.success(`已新建交易 ${name}`)
      }
      setTxnModal(null)
    } catch (cause) {
      showError(cause)
    } finally {
      setTxnSaving(false)
    }
  }

  /** 复制：同字段新起一条（名字加 `-副本`），脚本/配置一并带走。 */
  async function duplicateTxn(rule: MockRuleRow) {
    if (!instanceId) return
    const base = rule.name || `交易${rule.id}`
    try {
      await http.post(`/api/v1/mock-instances/${instanceId}/rules`, {
        ...rule, id: undefined, name: `${base}-副本`,
      })
      await loadRules(instanceId)
      message.success(`已复制为 ${base}-副本`)
    } catch (cause) {
      showError(cause)
    }
  }

  /** 启用 / 停用：只改 enabled（声明文件里那一行为准，这里是快捷开关）。 */
  async function toggleTxn(rule: MockRuleRow) {
    if (!instanceId) return
    const next = rule.enabled === 1 ? 0 : 1
    try {
      await http.put(`/api/v1/mock-instances/${instanceId}/rules/${rule.id}`, { ...rule, enabled: next })
      await loadRules(instanceId)
      message.success(next === 1 ? '已启用' : '已停用')
    } catch (cause) {
      showError(cause)
    }
  }

  /** 删除：调用点用 `Popconfirm` 确认（**不再用 `window.confirm`**）。 */
  async function deleteTxn(rule: MockRuleRow) {
    if (!instanceId) return
    try {
      await http.del(`/api/v1/mock-instances/${instanceId}/rules/${rule.id}`)
      setOpen((prev) => prev.filter((file) => file.txnId !== rule.id))
      await loadRules(instanceId)
      message.success('已删除')
    } catch (cause) {
      showError(cause)
    }
  }

  /** 全部展开 / 全部收起。 */
  function toggleExpandAll() {
    const all = rules.map((row) => `txn-${row.id}`)
    setExpandedKeys((prev) => (prev.length === all.length ? [] : all))
  }

  // ---------- 树的数据与节点渲染（S-172）----------

  /** key → 虚拟文件（选中叶子时据此打开编辑器）。 */
  const fileByKey = useMemo(() => {
    const map = new Map<string, VFile>()
    for (const rule of rules) {
      const txnName = rule.name || `交易${rule.id}`
      map.set(`${rule.id}-script`, { key: `${rule.id}-script`, txnId: rule.id, txnName, kind: 'script', label: runtimeFiles.script })
      map.set(`${rule.id}-meta`, { key: `${rule.id}-meta`, txnId: rule.id, txnName, kind: 'meta', label: runtimeFiles.meta })
    }
    return map
  }, [rules])

  /** 交易 → 两个虚拟文件。`title` 给纯文本兜底，实际渲染走 `titleRender`。 */
  const treeData = useMemo<TxnTreeNode[]>(() => rules.map((rule) => ({
    key: `txn-${rule.id}`,
    title: rule.name || `交易${rule.id}`,
    rule,
    children: [
      { key: `${rule.id}-script`, title: runtimeFiles.script, isLeaf: true, file: fileByKey.get(`${rule.id}-script`) },
      { key: `${rule.id}-meta`, title: runtimeFiles.meta, isLeaf: true, file: fileByKey.get(`${rule.id}-meta`) },
    ],
  })), [rules, fileByKey])

  /** 交易节点的「更多」菜单项。 */
  const txnMenuItems = (rule: MockRuleRow) => [
    { key: 'props', icon: <SettingOutlined />, label: '规则属性…（响应 / 模式）' },
    { type: 'divider' as const },
    { key: 'rename', icon: <EditOutlined />, label: '重命名' },
    { key: 'duplicate', icon: <CopyOutlined />, label: '复制' },
    { key: 'toggle', icon: <PoweroffOutlined />, label: rule.enabled === 1 ? '停用' : '启用' },
    { type: 'divider' as const },
    { key: 'delete', icon: <DeleteOutlined />, label: '删除', danger: true },
  ]

  function onTxnMenu(key: string, rule: MockRuleRow) {
    if (key === 'props') openRuleProps(rule)
    else if (key === 'rename') openRenameTxn(rule)
    else if (key === 'duplicate') void duplicateTxn(rule)
    else if (key === 'toggle') void toggleTxn(rule)
    else if (key === 'newSibling') {
      // 新建同级交易：与「新建交易」同一入口，只是**从某个交易的位置发起**——
      // 后端不记兄弟次序（order 由 order_index 管），所以名字上区分开就行
      setTxnModal({ mode: 'create', value: `交易${rules.length + 1}` })
    }
    else if (key === 'delete') setDeleteTarget(rule)
  }

  /** 实例菜单（S-178）：新建 / 重命名 / 删除——和交易菜单同一套 Dropdown。 */
  // S-298：表单填充改在**弹窗打开后**执行（useEffect 时序）——destroyOnHidden 下
  // 「先 setFieldsValue 再开弹窗」打的是未连接的 form 实例（antd 报警）。
  function onInstanceMenu(key: string) {
    if (key === 'create') {
      setInstanceModal({ mode: 'create' })
    } else if (key === 'rename' && instance) {
      setInstanceModal({ mode: 'rename', row: instance })
    } else if (key === 'delete' && instance) {
      setInstanceDelete(instance)
    }
  }

  /** 提交新建 / 重命名实例。**values 已由表单校验过**（onFinish 才进来），不必再 validateFields。 */
  async function submitInstanceModal(values: Record<string, unknown>) {
    setInstanceSaving(true)
    try {
      const payload = instancePayload(values)
      if (instanceModal?.mode === 'rename') {
        await http.put(`/api/v1/mock-instances/${instanceModal.row.id}`, { ...instanceModal.row, ...payload })
        message.success('已重命名实例')
      } else {
        const created = await http.post<{ id: number }>('/api/v1/mock-instances', payload)
        message.success('已创建实例')
        // 新建后直接切过去——用户接着就想在里面建交易
        if (created?.id) {
          const rows = await loadInstances()
          const fresh = rows.find((row) => row.id === created.id)
          if (fresh) {
            setInstanceId(fresh.id)
            // **换实例 ⇒ 重置展开态**（S-236）：上下文整个变了，展开态不该跟着走
            await loadRules(fresh.id, true)
          }
        }
      }
      setInstanceModal(null)
      await loadInstances()
    } catch (cause) {
      showError(cause)
    } finally {
      setInstanceSaving(false)
    }
  }

  /** 删除实例（Modal 确认后）。删完把剩下的第一个接上，别让 IDE 空着。 */
  async function confirmInstanceDelete() {
    const target = instanceDelete
    setInstanceDelete(null)
    if (!target) return
    try {
      await http.del(`/api/v1/mock-instances/${target.id}`)
      message.success('已删除实例')
      const rows = await loadInstances()
      const next = rows.find((row) => row.id !== target.id) ?? null
      setInstanceId(next ? next.id : null)
      setRules([])
      setOpen([])
      setActiveKey(null)
      // **换实例 ⇒ 重置展开态**（S-236）
      if (next) await loadRules(next.id, true)
    } catch (cause) {
      showError(cause)
    }
  }

  // ---------- 环境池（S-191：从原工作台搬进 IDE）----------

  // S-298：表单填充改在**弹窗打开后**执行（useEffect 时序）。
  function openPoolCreate() {
    setEditingPool(null)
    setPoolOpen(true)
  }
  function openPoolEdit(row: EnvPool) {
    setEditingPool(row)
    setPoolOpen(true)
  }
  async function submitPool(values: Record<string, unknown>) {
    setPoolSaving(true)
    try {
      // P5/S-215 池合并：环境池在 ops_pool——经 ops API 维护（自动标 MOCK 域；需 ops:action 权限）
      const payload = { ...values, nodeIds: values.nodeIds ?? [], domains: 'MOCK', form: values.form ?? 'CONTAINER' }
      if (editingPool) {
        await http.put(`/api/v1/ops/pools/${editingPool.id}`, payload)
      } else {
        await http.post('/api/v1/ops/pools', payload)
      }
      message.success('已保存环境池')
      setPoolOpen(false)
      await loadNodesAndPools()
    } catch (cause) {
      showError(cause)
    } finally {
      setPoolSaving(false)
    }
  }
  async function removePool(row: EnvPool) {
    try {
      await http.del(`/api/v1/ops/pools/${row.id}`)
      message.success('已删除环境池')
      await loadNodesAndPools()
    } catch (cause) {
      showError(cause)
    }
  }

  // ---------- 规则属性（配置模式：响应码 / 头 / 体 / 延时 + 脚本⇄配置开关）----------

  // S-298：表单填充改在**弹窗打开后**执行（useEffect 时序）。
  function openRuleProps(rule: MockRuleRow) {
    setRulePropsTarget(rule)
    setRulePropsOpen(true)
  }
  async function submitRuleProps(values: Record<string, unknown>) {
    if (!instanceId || !rulePropsTarget) return
    setRulePropsSaving(true)
    try {
      await http.put(`/api/v1/mock-instances/${instanceId}/rules/${rulePropsTarget.id}`, {
        ...rulePropsTarget,
        respStatus: values.respStatus, respHeaders: values.respHeaders,
        respBody: values.respBody, delayMs: values.delayMs,
        scriptMode: values.scriptMode ? 1 : 0,
      })
      message.success('规则属性已保存')
      setRulePropsOpen(false)
      await loadRules(instanceId)
    } catch (cause) {
      showError(cause)
    } finally {
      setRulePropsSaving(false)
    }
  }

  /**
   * **右键菜单的目标**（S-236）：记「在哪儿右键的」，菜单内容据此变。
   *
   * <p><b>为什么不用自己画浮层</b>：此前是**手搓的 div 菜单**（自己算定位、自己画阴影圆角、
   * 悬停反色突兀）⇒ 与全站 antd 菜单**两套皮**，同一页面里「实例管理」用的是 antd Dropdown、
   * 「交易右键」用的是自制浮层，**摆在一起明显违和**。现改用 antd {@link Dropdown}
   * 的 contextMenu 触发 ⇒ 阴影、圆角、间距、悬停、键盘可达**全是 antd 那一套**。</p>
   */
  const [ctxMenu, setCtxMenu] = useState<IdeContextMenu | null>(null)

  const closeCtxMenu = useCallback(() => setCtxMenu(null), [])

  // 菜单开着时，按 Esc 要收（否则菜单粘在屏幕上）
  useEffect(() => {
    if (!ctxMenu) return
    // **keyup 而不是 keydown**：antd 的树 / Monaco 在 keydown 上会拦并 stopPropagation，
    // document 上就收不到；keyup 它们一般不管，且对 Esc 这种「松开即生效」的键没有副作用。
    // 另外 `event.key` 也要兜底——IME 合成期的 keyup 可能缺字段。
    const onKey = (event: KeyboardEvent) => { if ((event.key ?? '') === 'Escape') closeCtxMenu() }
    document.addEventListener('keyup', onKey, true)
    return () => {
      document.removeEventListener('keyup', onKey, true)
    }
  }, [ctxMenu, closeCtxMenu])

  /**
   * 右键：**交易节点**（S-236）。
   *
   * <p><b>只记录目标，不拦事件</b>：菜单本体是 antd Dropdown（`trigger={['contextMenu']}`），
   * 它挂在**左树容器**上、靠冒泡收到 contextMenu 来弹菜单 ⇒ 这里若 {@code stopPropagation}，
   * antd 就收不到，菜单不会弹。原生菜单由 antd 统一拦。</p>
   */
  function onTxnContextMenu(event: React.MouseEvent, rule: MockRuleRow) {
    event.preventDefault()
    setCtxMenu({ x: event.clientX, y: event.clientY, kind: 'txn', rule })
  }

  /** 右键：**文件节点**——「重命名」在这里等于「改交易名」，因为文件名由交易名派生。 */
  function onFileContextMenu(event: React.MouseEvent, file: VFile) {
    event.preventDefault()
    setCtxMenu({ x: event.clientX, y: event.clientY, kind: 'file', file })
  }

  /** 右键：**编辑器空白处**——保存（当前脏文件）。 */
  function onBlankContextMenu(event: React.MouseEvent) {
    event.preventDefault()
    setCtxMenu({ x: event.clientX, y: event.clientY, kind: 'blank' })
  }

  function runCtxCommand(key: string) {
    const menu = ctxMenu
    closeCtxMenu()
    if (!menu) return
    if (menu.kind === 'txn') { onTxnMenu(key, menu.rule); return }
    if (menu.kind === 'file') {
      if (key === 'close') closeFile(menu.file.key)
      else if (key === 'rename') {
        const rule = rules.find((row) => row.id === menu.file.txnId)
        if (rule) openRenameTxn(rule)
      }
      return
    }
    if (key === 'save') void saveActive()
    else if (key === 'newTxn') openCreateTxn()
  }

  /**
   * 右键菜单的条目——**antd 的 `MenuProps['items']` 形状**（S-236）。
   *
   * <p>此前是自定义的 {@code CtxItem} 联合类型 + 手搓浮层；改用 antd 的形状后，
   * 阴影 / 圆角 / 间距 / 悬停 / 分隔线 / 禁用态**全走 antd** ⇒ 与同页其它菜单同一套皮。</p>
   *
   * <p>**不在眼前的类型不进菜单**（VS Code 也是这个规矩）。</p>
   */
  const ctxMenuItems = (): NonNullable<MenuProps['items']> => {
    const menu = ctxMenu
    if (!menu) return []
    if (menu.kind === 'txn') {
      const rule = menu.rule
      // 只读用户：右键只给「规则属性…」（看+改配置模式的响应），改结构 / 删除要 mock:manage
      return [
        { key: 'props', icon: <SettingOutlined />, label: '规则属性…' },
        ...(canManage ? ([
          { key: 'rename', icon: <EditOutlined />, label: '重命名' },
          { key: 'duplicate', icon: <CopyOutlined />, label: '复制' },
          { key: 'toggle', icon: <PoweroffOutlined />, label: rule.enabled === 1 ? '停用' : '启用' },
          { key: 'newSibling', icon: <PlusOutlined />, label: '新建同级交易' },
        ] as NonNullable<MenuProps['items']>) : []),
        ...(canManage ? ([
          { type: 'divider' },
          { key: 'delete', icon: <DeleteOutlined />, label: '删除', danger: true },
        ] as NonNullable<MenuProps['items']>) : []),
      ]
    }
    if (menu.kind === 'file') {
      return [
        ...(canManage ? ([
          { key: 'rename', icon: <EditOutlined />, label: '重命名（改交易名）' },
        ] as NonNullable<MenuProps['items']>) : []),
        { key: 'close', icon: <FileTextOutlined />, label: '关闭' },
      ]
    }
    return [
      ...(canManage ? ([
        { key: 'save', icon: <SaveOutlined />, label: '保存（Ctrl/Cmd+S）', disabled: !dirty },
        { key: 'newTxn', icon: <PlusOutlined />, label: '新建交易' },
      ] as NonNullable<MenuProps['items']>) : []),
    ]
  }

  /** 自定义节点渲染：交易 = 文件夹图标 + 名 + 徽标 + 「更多」；文件 = 文件图标 + 名（+ 脏标记）。 */
  function renderTreeNode(node: TxnTreeNode) {
    if (node.rule) {
      const rule = node.rule
      return (
        <span
          style={{ display: 'inline-flex', alignItems: 'center', gap: 6, width: '100%' }}
          onContextMenu={(event) => onTxnContextMenu(event, rule)}
        >
          <FolderOpenOutlined style={{ color: token.colorTextTertiary }} />
          <span style={{ flex: 1, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
            {rule.name || `交易${rule.id}`}
          </span>
          {rule.enabled !== 1 && <Tag color="warning" style={{ marginInlineEnd: 0 }}>停用</Tag>}
          <Tag style={{ marginInlineEnd: 0 }} color={rule.scriptMode === 1 ? 'blue' : 'default'}>
            {rule.scriptMode === 1 ? '脚本' : '配置'}
          </Tag>
          {canManage && (
            <Dropdown trigger={['click']} menu={{ items: txnMenuItems(rule), onClick: ({ key }) => onTxnMenu(key, rule) }}>
              <Button type="text" size="small" icon={<MoreOutlined />}
                style={{ width: 22, height: 22, minWidth: 22 }}
                onClick={(event) => event.stopPropagation()} />
            </Dropdown>
          )}
        </span>
      )
    }
    const file = node.file
    return (
      <span
        style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}
        onContextMenu={file ? (event) => onFileContextMenu(event, file) : undefined}
      >
        <FileTextOutlined style={{ color: token.colorTextTertiary }} />
        <span>{String(node.title ?? '')}{file && drafts[file.key] !== undefined ? ' •' : ''}</span>
      </span>
    )
  }

  async function doDeploy() {
    if (!instance) return
    setBusy(true)
    setStatus('部署中（经运维中心编排）…')
    try {
      // **镜像取自运行时清单**（S-234 P3）：真源是 mock_runtime 表，不是代码常量。
      const image = await mockRuntimes.containerImage(http, instance.runtimeCode)
      const outcome = await deployInstance(http, instance, image)
      // **按稳定键**（S-234 P2），不是中文显示名
      await writeStatus(http, instance, outcome, BUILTIN_DEPLOY)
      setStatus(outcome.ok ? '部署成功（实例已拉起）' : `部署状态：${outcome.status}（去编排页看明细）`)
      await loadInstances()
    } catch (cause) {
      setStatus('部署失败')
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  async function doStop() {
    if (!instance) return
    setBusy(true)
    setStatus('停止中…')
    try {
      const outcome = await stopInstance(http, instance)
      await writeStatus(http, instance, outcome, BUILTIN_STOP)
      setStatus(outcome.ok ? '已停止' : `停止状态：${outcome.status}`)
      await loadInstances()
    } catch (cause) {
      setStatus('停止失败')
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  async function doDispatch() {
    if (!instance) return
    setBusy(true)
    setStatus('下发交易组…')
    try {
      const outcome = await dispatchInstance(http, instance)
      setStatus(outcome.ok ? '已下发（disguiser 5s 热加载）' : `下发状态：${outcome.status}`)
    } catch (cause) {
      setStatus('下发失败')
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  async function doPack() {
    if (!instance) return
    try {
      const pack = await packAndDownload(http, instance)
      message.success(`已打包 ${pack.txnCount} 个交易：${pack.fileName}`)
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <div style={{
      display: 'flex', flexDirection: 'column', flex: 1, minHeight: 0,
      background: token.colorBgContainer, border: `1px solid ${token.colorBorderSecondary}`,
      borderRadius: token.borderRadiusLG, overflow: 'hidden',
    }}>
      {/* 标题栏：**实例上下文进标题**（S-225 §1.5）——「正在编辑哪个挡板」是标题的一部分，
          不是工具条上的一个控件。工具条只留**动作**。 */}
      <div style={{
        display: 'flex', alignItems: 'center', gap: 8, padding: '8px 12px',
        borderBottom: `1px solid ${token.colorBorderSecondary}`, flexWrap: 'wrap', rowGap: 6,
      }}>
        <Typography.Text strong>
          挡板脚本{instance ? ` · ${instance.name}` : ''}
        </Typography.Text>
        {instance && (
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>:{instance.httpPort}</Typography.Text>
        )}
        {instance && (
          <Tag color={instance.status === 'RUNNING' ? 'green' : 'default'}>
            {instance.status === 'RUNNING' ? '运行中' : instance.status === 'STOPPED' ? '已停止' : '未知'}
          </Tag>
        )}
        {/* **返回列表**：从 IDE 回「挡板管理」——S-225 的「一条路」：列表 → IDE → 回列表。
            没有它的话，用户在 IDE 里就没有回到总览的入口。 */}
        <Button size="small" icon={<ArrowLeftOutlined />} onClick={() => navigate('/mock')}>
          返回列表
        </Button>
        {/* 实例下拉：**只在没有路由 id 时显示**（S-225）——
            从列表页点进来时上下文已确定（就是那一个挡板），再选一次是重复选择；
            旧深链（无 id）才需要它。 */}
        {!routeInstanceId && (
          <Select
            size="small" style={{ width: 200 }} placeholder="选挡板实例"
            value={instanceId ?? undefined}
            onChange={(value) => {
              setInstanceId(value); setOpen([]); setActiveKey(null)
              // **换实例 ⇒ 重置展开态**（S-236）；其余重新加载**不动**展开态
              void loadRules(value, true)
            }}
            options={instances.map((row) => ({ value: row.id, label: `${row.name} (:${row.httpPort})` }))}
          />
        )}
        {/* **新建挡板**：放实例选择器**旁边**、带文字标签。
         *
         * <p>原来这个入口在左树标题栏里一个 **20×20 的 `⋯` 图标**后面（title 是「实例管理」）——
         * 功能在、但**看不见**：用户报「无法创建挡板」不是接口缺，是**入口藏得太深**。
         * 挡板实例是这页的**主对象**，「建一个」是该页最该显眼的动作，故摆到工具条上、
         * 紧挨着实例选择器（选不中实例时唯一能做的事就是先建一个）。</p>
         */}
        {canManage && (
          <Button size="small" icon={<PlusOutlined />}
            onClick={() => setInstanceModal({ mode: 'create' }) }>
            新建挡板
          </Button>
        )}

        <Divider type="vertical" style={{ margin: 0 }} />
        {canManage && (
          <Button size="small" icon={<PlusOutlined />} disabled={!instanceId}
            onClick={openCreateTxn}>新建交易</Button>
        )}
        <Tooltip title="Ctrl/Cmd + S">
          {/* 有改动才变主色——没改动时保持默认灰，一眼看得出「无需保存」 */}
          <Button size="small" type={dirty ? 'primary' : 'default'} icon={<SaveOutlined />}
            disabled={!canManage || !dirty || busy} onClick={() => void saveActive()}>保存{dirty ? ' •' : ''}</Button>
        </Tooltip>

        <div style={{ flex: 1 }} />

        {/* **运行时线**：部署 / 停止——管「这个挡板跑起来没有」。
         *
         * <p>原先四个按钮并排（部署·停止·下发·打包），看不出各自管什么。
         * 实际它们是**两条线**：这一组改**运行时**（换 jar 要重新部署），
         * 下一组改**交易内容**（加一条规则只要下发）。生命周期不同，故分开摆。</p> */}
        <Space size={4}>
          <Tooltip title={RUNTIME_LINE_HINT}>
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>运行时</Typography.Text>
          </Tooltip>
          {/* **「启动」而不是「部署」**（S-236）：用户心里想的是「这个挡板现在跑着没有」，
              不是「执行哪个编排动作」。「部署」是实现词（后端编排动作名），摆在这里费解。 */}
          <Button size="small" disabled={!canManage || !instance || instance.external === 1 || busy} onClick={() => void doDeploy()}>启动</Button>
          <Button size="small" disabled={!canManage || !instance || instance.external === 1 || busy} onClick={() => void doStop()}>停止</Button>
        </Space>

        {/* **交易线**：导出交易组 / 生效到目标机——管「这个挡板对外答什么」。 */}
        <Space size={4}>
          <Tooltip title={TXN_LINE_HINT}>
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>交易</Typography.Text>
          </Tooltip>
          <Button size="small" disabled={!instance} onClick={() => void doPack()}>导出交易组</Button>
          <Button size="small" disabled={!canManage || !instance || instance.external === 1 || busy} onClick={() => void doDispatch()}>生效到目标机</Button>
        </Space>

        <Divider type="vertical" style={{ margin: 0 }} />
        <Button size="small" icon={<ApartmentOutlined />}
          onClick={() => { setPoolDrawer(true); void loadNodesAndPools() }}>环境池</Button>
      </div>

      {/* 主体：左树 + 右编辑器 */}
      <div style={{ display: 'flex', flex: 1, minHeight: 0 }}>
        {/* **右键菜单用 antd Dropdown**（S-236）：受控（`open` 随 `ctxMenu`），
            触发方式是 contextMenu ⇒ 位置由 antd 算，样式与全站菜单同一套。
            此前是**手搓的 div 浮层**（自己定位、自己画阴影圆角、悬停反色突兀）
            ⇒ 与同页的 antd 菜单**两套皮**，摆在一起明显违和。 */}
        <Dropdown
          trigger={['contextMenu']}
          open={ctxMenu !== null}
          onOpenChange={(open) => { if (!open) closeCtxMenu() }}
          menu={{
            items: ctxMenuItems(),
            onClick: ({ key }) => runCtxCommand(key),
          }}
        >
        <div style={{
          width: 260, borderRight: `1px solid ${token.colorBorderSecondary}`,
          background: token.colorFillQuaternary, overflow: 'auto', padding: '6px 0',
        }}
          onContextMenu={(event) => {
            // 树内空白处（不是某个节点）也拦原生菜单——给人「这里也能右键」的一致性。
            // 节点自己在 titleRender 里各自拦并 stopPropagation，不会走到这。
            if ((event.target as HTMLElement).closest('.ant-tree-treenode')) return
            event.preventDefault()
            setCtxMenu({ x: event.clientX, y: event.clientY, kind: 'blank' })
          }}
        >
          <div style={{
            display: 'flex', alignItems: 'center', padding: '2px 8px 4px 12px',
            fontSize: 11, color: token.colorTextTertiary, letterSpacing: 1,
          }}>
            {canManage && (
              <Dropdown trigger={['click']} menu={{
                items: [
                  { key: 'create', icon: <PlusOutlined />, label: '新建实例' },
                  ...(instance ? [
                    { key: 'rename', icon: <EditOutlined />, label: `重命名「${instance.name}」` },
                    { type: 'divider' as const },
                    { key: 'delete', icon: <DeleteOutlined />, label: '删除实例', danger: true },
                  ] : []),
                ],
                onClick: ({ key }) => onInstanceMenu(key),
              }}>
                <Button type="text" size="small" icon={<MoreOutlined />}
                  style={{ width: 20, height: 20, minWidth: 20, padding: 0, marginInlineEnd: 4 }}
                  title="实例管理（新建 / 重命名 / 删除）" />
              </Dropdown>
            )}
            <span style={{ flex: 1 }}>交易（{rules.length}）</span>
            {rules.length > 0 && (
              <Button type="text" size="small" style={{ fontSize: 11, padding: '0 4px', height: 20 }}
                onClick={toggleExpandAll}>
                {expandedKeys.length === rules.length ? '全部收起' : '全部展开'}
              </Button>
            )}
          </div>
          {rules.length === 0 ? (
            <div style={{ padding: '4px 12px', fontSize: 12, color: token.colorTextTertiary }}>
              {instanceId ? '该实例还没有交易——点上方「新建交易」' : '先在上方选一个挡板实例'}
            </div>
          ) : (
            <Tree
              blockNode
              treeData={treeData}
              expandedKeys={expandedKeys}
              onExpand={(keys) => setExpandedKeys(keys.map(String))}
              selectedKeys={activeKey ? [activeKey] : []}
              onSelect={(keys) => {
                const key = String(keys[0] ?? '')
                if (!key) return
                // 交易节点：点击 = 折叠 / 展开（不进编辑器）；文件节点：打开
                if (key.startsWith('txn-')) {
                  setExpandedKeys((prev) => (prev.includes(key) ? prev.filter((k) => k !== key) : [...prev, key]))
                  const rule = rules.find((row) => `txn-${row.id}` === key)
                  if (rule) setSelected({ kind: 'txn', rule })
                  return
                }
                const file = fileByKey.get(key)
                if (file) openFile(file)
              }}
              titleRender={(node) => renderTreeNode(node as TxnTreeNode)}
              style={{ background: 'transparent', fontSize: 12 }}
            />
          )}
        </div>
        </Dropdown>
          {/* 标签栏。**双击空白处 = 新建交易**（VS Code 习惯）：点在标签之间的空隙才算 */}
          {/* **实例状态面板**（S-221）：运行时与交易**两条线**分开显示（细节见组件内注释） */}

        <div style={{ flex: 1, display: 'flex', flexDirection: 'column', minWidth: 0 }}>
          <div
            onDoubleClick={(event) => {
              if ((event.target as HTMLElement).closest('[data-ide-tab]')) return
              if (canManage) openCreateTxn()
            }}
            style={{
              display: 'flex', overflowX: 'auto',
              borderBottom: `1px solid ${token.colorBorderSecondary}`, background: token.colorFillQuaternary,
            }}
          >
            {open.map((file) => {
              const isActive = activeKey === file.key
              const isDirty = drafts[file.key] !== undefined
              return (
                <div key={file.key} data-ide-tab={file.key}
                  onClick={() => setActiveKey(file.key)}
                  style={{
                    display: 'flex', alignItems: 'center', gap: 6, padding: '5px 12px', fontSize: 12,
                    cursor: 'pointer', whiteSpace: 'nowrap',
                    background: isActive ? token.colorBgContainer : 'transparent',
                    borderBottom: isActive ? `2px solid ${token.colorPrimary}` : '2px solid transparent',
                    color: isActive ? token.colorText : token.colorTextSecondary,
                  }}
                >
                  {file.txnName}/{file.label}{isDirty ? ' •' : ''}
                  <span onClick={(event) => { event.stopPropagation(); closeFile(file.key) }}
                    style={{ color: token.colorTextTertiary }}>×</span>
                </div>
              )
            })}
          </div>

          <MockInstanceStatus instance={instance} rules={rules} />

          {/* **编辑器空白处**的右键菜单（S-236）：单独一个 antd Dropdown——
              它在**树容器之外**（右侧编辑区），收不到树那个 Dropdown 的 contextMenu。
              ⚠️ **Monaco 内部有自己的右键菜单**（复制 / 粘贴 / 格式化），不该被抢——
              故这里只挂**编辑器容器**，Monaco 自己的菜单照常用。 */}
          <Dropdown
            trigger={['contextMenu']}
            open={ctxMenu?.kind === 'blank'}
            onOpenChange={(open) => { if (!open) closeCtxMenu() }}
            menu={{
              items: ctxMenuItems(),
              onClick: ({ key }) => runCtxCommand(key),
            }}
          >
          <div style={{ flex: 1, minHeight: 0, padding: 8 }} onContextMenu={onBlankContextMenu}>
            {active && activeRule ? (
              <CodeEditor
                height="100%"
                path={active.key}
                language={active.kind === 'meta' ? runtimeFiles.metaLanguage : runtimeFiles.scriptLanguage}
                value={drafts[active.key] ?? fileText(active, activeRule)}
                onChange={(text) => setDrafts((prev) => ({ ...prev, [active.key]: text }))}
              />
            ) : (
              <Empty style={{ marginTop: 60 }}
                description={<span style={{ color: token.colorTextTertiary }}>从左侧选一个交易文件开始</span>} />
            )}
          </div>
          </Dropdown>
        </div>
      </div>

      {/* 状态栏 */}
      <div style={{
        display: 'flex', alignItems: 'center', gap: 12, padding: '4px 12px', fontSize: 12,
        borderTop: `1px solid ${token.colorBorderSecondary}`,
        background: token.colorFillQuaternary, color: token.colorTextSecondary,
      }}>
        <span>{instance ? `实例 ${instance.name} :${instance.httpPort}${instance.workDir ? ` · ${instance.workDir}` : ''}` : '未选实例'}</span>
        {/* **运行时实现**（S-234 P3）：让用户看得见「这个挡板跑的是哪种实现」——
            此前「实现」是代码里的隐含概念，界面上完全看不见。 */}
        {instance && (
          <span>运行时 {instance.runtimeCode || 'disguiser'}</span>
        )}
        {active && <span>{active.txnName}/{active.label}{dirty ? '（未保存）' : ''}</span>}
        <span style={{ flex: 1 }} />
        <span>{status}</span>
      </div>

      {/* 右键菜单：antd Dropdown（受控），挂在左树容器上——见上面的 <Dropdown>。 */}

      {/* 新建 / 重命名交易（S-172：替换原先的 window.prompt） */}
      <Modal
        title={txnModal?.mode === 'rename' ? '重命名交易' : '新建交易'}
        open={txnModal !== null}
        onCancel={() => setTxnModal(null)}
        onOk={() => void submitTxnModal()}
        confirmLoading={txnSaving}
        okText={txnModal?.mode === 'rename' ? '保存' : '创建'}
        destroyOnHidden
      >
        <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
          交易名决定分发到挡板时 zip 里的目录名。
        </Typography.Paragraph>
        <Input
          autoFocus value={txnModal?.value ?? ''}
          placeholder="如 订单查询"
          onChange={(event) => setTxnModal((prev) => (prev ? { ...prev, value: event.target.value } : prev))}
          onPressEnter={() => void submitTxnModal()}
        />
      </Modal>

      {/* 删除交易确认（S-172：替换原先的 window.confirm） */}
      <Modal
        title="删除交易"
        open={deleteTarget !== null}
        onCancel={() => setDeleteTarget(null)}
        onOk={async () => {
          const target = deleteTarget
          setDeleteTarget(null)
          if (target) await deleteTxn(target)
        }}
        okText="删除" okButtonProps={{ danger: true }}
        destroyOnHidden
      >
        删除交易「{deleteTarget?.name || deleteTarget?.path}」？其交易目录不再进包。
      </Modal>

      {/* 新建 / 重命名实例（S-178：实例配置也搬进 IDE）。表单用共用件，与 /mock 工作台同一份。
        *
        * <p><b>新建走「三步向导」**（S-234 P7）：基本信息 → 运行时 → 部署目标。
        * 此前是一张**平铺表单**（十来个字段挤一屏）⇒ 用户面对字段墙，不知道先填哪个。
        * **重命名仍用原表单**——改名只涉及名称，走三步是多余的。</p> */}
      <Modal
        title={instanceModal?.mode === 'rename' ? `重命名实例：${instanceModal.row.name}` : '新建挡板实例'}
        open={instanceModal !== null}
        onCancel={() => setInstanceModal(null)}
        footer={instanceModal?.mode === 'rename' ? undefined : null}
        confirmLoading={instanceSaving}
        okText={instanceModal?.mode === 'rename' ? '保存' : '创建'}
        width={620}
        destroyOnHidden
      >
        {instanceModal?.mode === 'rename' ? (
          <MockInstanceForm http={http} form={instanceForm} editing={null}
            onSubmit={(values) => void submitInstanceModal(values)} />
        ) : (
          <MockInstanceWizard http={http} form={instanceForm} editing={null}
            busy={instanceSaving}
            onClose={() => setInstanceModal(null)}
            onSubmit={(values) => void submitInstanceModal(values)} />
        )}
      </Modal>

      {/* 删除实例确认（连带其交易规则一并删） */}
      <Modal
        title="删除实例"
        open={instanceDelete !== null}
        onCancel={() => setInstanceDelete(null)}
        onOk={() => void confirmInstanceDelete()}
        okText="删除" okButtonProps={{ danger: true }}
        destroyOnHidden
      >
        删除实例「{instanceDelete?.name}」？其名下的**交易规则会一并删除**，且**不会清理目标机上
        已下发的交易目录**（那需要连到挡板机操作）。
      </Modal>

      {/* 环境池（S-191 搬进 IDE · S-221 抽出成独立组件）：低频配置，收在抽屉里 */}
      <MockEnvPoolDrawer
        open={poolDrawer}
        onClose={() => setPoolDrawer(false)}
        onCancelForm={() => setPoolOpen(false)}
        canManage={canManage}
        pools={pools}
        nodes={nodes}
        form={poolForm}
        editing={editingPool}
        modalOpen={poolOpen}
        saving={poolSaving}
        onReload={() => void loadNodesAndPools()}
        onCreate={openPoolCreate}
        onEdit={openPoolEdit}
        onRemove={(row) => void removePool(row)}
        onSubmit={(values) => void submitPool(values)}
      />

      {/* 规则属性（配置模式）：响应码 / 头 / 体 / 延时 + 脚本⇄配置开关 */}
      <Modal
        title={rulePropsTarget ? `规则属性：${rulePropsTarget.name || rulePropsTarget.path}` : '规则属性'}
        open={rulePropsOpen} onCancel={() => setRulePropsOpen(false)} confirmLoading={rulePropsSaving}
        okText="保存" okButtonProps={{ disabled: !canManage }}
        onOk={() => ruleForm.submit()} width={620} destroyOnHidden
      >
        <Form form={ruleForm} layout="vertical"
          onFinish={(values) => void submitRuleProps(values as Record<string, unknown>)}>
          <Form.Item name="scriptMode" label="脚本模式" valuePropName="checked" initialValue={false}>
            <Switch checkedChildren="脚本" unCheckedChildren="配置" />
          </Form.Item>
          <Typography.Paragraph type="secondary" style={{ fontSize: 12, marginTop: -8 }}>
            脚本模式：响应由 `main.groovy` 决定（下面的响应字段不生效）；配置模式：直接给固定响应（下面四个字段生效）。
          </Typography.Paragraph>
          <Space size={12}>
            <Form.Item name="respStatus" label="响应状态" initialValue={200}>
              <InputNumber min={100} max={599} style={{ width: 120 }} />
            </Form.Item>
            <Form.Item name="delayMs" label="延时(ms)" initialValue={0}>
              <InputNumber min={0} step={100} style={{ width: 140 }} />
            </Form.Item>
          </Space>
          <Form.Item name="respHeaders" label="响应头（JSON 数组 [{name,value}]）">
            <Input.TextArea rows={2} placeholder='[{"name":"Content-Type","value":"application/json"}]' />
          </Form.Item>
          <Form.Item name="respBody" label="响应体">
            <Input.TextArea rows={4} placeholder='{"code":0,"msg":"ok"}' />
          </Form.Item>
        </Form>
      </Modal>
    </div>
  )
}
