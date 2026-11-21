import { useCallback, useEffect, useRef, useState } from 'react'
import type { MenuProps } from 'antd'
import type { ReactNode } from 'react'
import { Dropdown, Tag, Typography, message } from 'antd'
import { CopyOutlined, DeleteOutlined, EditOutlined, EyeInvisibleOutlined, EyeOutlined, PlusOutlined } from '@ant-design/icons'
import { showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { useEditorDebugLog } from './useEditorDebugLog'
import { editorPalette, useEditorPrefs, useResolvedTheme } from './ScriptEditorOptions'
import type { ScriptVersionRow } from './ScriptEditorOptions'
import { DEBUG_DONE, elementIcon, findNode, toEditorTreeData } from './scenarioModel'
import type { CatalogItem, CheckItem, DebugError, DebugRun, DebugSampler, Diagnostic, EditorTreeNode, JmxNode, JmxProp, ScriptNode } from './scenarioModel'

// **脚本编辑器域的状态与处理器**（S-217Ⓑ 前置拆分，S-210 口径：只搬家不改行为）：
// JMeter 风格编辑器的元件树 / 属性面板 / 结构操作 / 校验 / 调试轮询 / 运行日志——
// 由页面组件**无条件调用**，状态生命周期与钩子序不变；load / scriptTree 经参数传入。

export function useScriptEditor({ http, base, canManage, load, scriptTree }: {
  http: PluginPageProps['http']
  base: string
  canManage: boolean
  load: () => Promise<void>
  scriptTree: ScriptNode[]
}) {
  const dbg = useEditorDebugLog({ http, base })
  const { debugRun, setDebugRun, debugReport, setDebugReport, loadDebugReport, stopDebug,
    editorLog, setEditorLog, logOpen, setLogOpen, logLevel, setLogLevel, logHeight, setLogHeight, logResizeRef, logResizing, setLogResizing,
    pushLog, logRank } = dbg
  /** 「调试」→ JMeter 风格脚本编辑器：元件树 + 选中元件的属性 */
  const [editorOpen, setEditorOpen] = useState(false)
  const [editorTree, setEditorTree] = useState<JmxNode[]>([])
  const [selectedPath, setSelectedPath] = useState('')
  const [editorAttrs, setEditorAttrs] = useState<Record<string, string>>({})
  const [editorProps, setEditorProps] = useState<JmxProp[]>([])
  const [editorDiagnostics, setEditorDiagnostics] = useState<Diagnostic[] | null>(null)
  /** 编辑器**选项**（对应 JMeter 菜单栏的「选项」）：主题 / 日志级别 / 字号 / 运行前自动保存，按本机记住 */
  const [editorPrefs] = useEditorPrefs()
  const editorDark = useResolvedTheme(editorPrefs.theme) === 'dark'
  const palette = editorPalette(editorDark)
  /** 元件树的展开键（「全部展开 / 全部折叠」要控制它，所以是受控的） */
  const [expandedKeys, setExpandedKeys] = useState<string[]>([])
  /** 「日志查看」= 脚本版本历史弹窗 */
  const [versionHistoryOpen, setVersionHistoryOpen] = useState(false)
  /** 脚本编辑器：左「元件树」宽度（分隔条可拖拽调宽，需求 28-2b） */
  const [treeWidth, setTreeWidth] = useState(380)
  const [resizing, setResizing] = useState(false)
  const resizeStart = useRef({ x: 0, width: 380 })
  const [editorBusy, setEditorBusy] = useState(false)
  /** 「脚本确认表」：确认项（自动判定 + 人工复核） */
  const [checkOpen, setCheckOpen] = useState(false)
  const [checkItems, setCheckItems] = useState<CheckItem[]>([])
  const [checkBusy, setCheckBusy] = useState(false)
  /** 函数助手弹窗。 */
  const [fnHelperOpen, setFnHelperOpen] = useState(false)


  /** 打开脚本确认表：解析脚本产出确认项（并上已存的人工复核） */
  async function openChecklist() {
    setCheckBusy(true)
    try {
      const data = await http.get<{ items: CheckItem[] }>(`${base}/script-checklist`)
      setCheckItems(data?.items ?? [])
      setCheckOpen(true)
    } catch (cause) {
      showError(cause)
    } finally {
      setCheckBusy(false)
    }
  }

  /** 保存人工复核 */
  async function saveChecklist() {
    setCheckBusy(true)
    try {
      await http.post(`${base}/script-checklist`, {
        items: checkItems.map((item) => ({ key: item.key, satisfied: item.satisfied, note: item.note })),
      })
      message.success('已保存脚本确认表')
      setCheckOpen(false)
    } catch (cause) {
      showError(cause)
    } finally {
      setCheckBusy(false)
    }
  }
  /** 右键「添加」菜单的元件目录（打开编辑器时拉一次） */
  const [catalog, setCatalog] = useState<CatalogItem[]>([])
  /** 右键「重命名」弹窗 */
  const [renameOpen, setRenameOpen] = useState(false)
  const [renamePath, setRenamePath] = useState('')
  const [renameValue, setRenameValue] = useState('')
  /** 右键「剪切 / 复制」的剪贴板：源元件地址 + 是否剪切（粘贴时下发给后端做深拷贝/迁移） */
  const [clip, setClip] = useState<{ path: string; cut: boolean } | null>(null)
  // 拖拽分隔条调「元件树」宽度（需求 28-2b）：按住左右拖，宽度夹在 220–720
  useEffect(() => {
    if (!resizing) {
      return
    }
    const { x: startX, width: startWidth } = resizeStart.current
    const onMove = (event: MouseEvent) => {
      setTreeWidth(Math.min(720, Math.max(220, startWidth + (event.clientX - startX))))
    }
    const onUp = () => setResizing(false)
    document.body.style.userSelect = 'none'
    window.addEventListener('mousemove', onMove)
    window.addEventListener('mouseup', onUp)
    return () => {
      document.body.style.userSelect = ''
      window.removeEventListener('mousemove', onMove)
      window.removeEventListener('mouseup', onUp)
    }
  }, [resizing])
  /** 「查看脚本」= 打开 **JMeter 风格脚本视图**（左元件树 + 右元件面板，1:1 照 JMeter 的排版；属性可改） */
  async function openScriptEditor() {
    setEditorOpen(true)
    setEditorDiagnostics(null)
    setSelectedPath('')
    await Promise.all([refreshEditorTree(), loadCatalog()])
    // 打开即**自动校验**（不再单列「校验」按钮）
    await runDiagnostics()
  }

  /** 拉「可添加元件」目录（右键「添加」子菜单用） */
  async function loadCatalog() {
    try {
      const result = await http.post<{ catalog: CatalogItem[] }>(`${base}/script/element/ops`, { op: 'catalog' })
      setCatalog(result?.catalog ?? [])
    } catch {
      setCatalog([])
    }
  }

  /**
   * 右键菜单的**结构操作**：启用/禁用、复制、删除、添加都走这个接口。
   * 成功后刷新元件树与线程组（结构变了，压力配置的单元表也要跟着变）。
   */
  async function runElementOp(op: string, path: string, extra: Record<string, unknown> = {}) {
    setEditorBusy(true)
    try {
      await http.post(`${base}/script/element/ops`, { op, path, ...extra })
      message.success('已暂存（点「保存」才成版本）')
      pushLog('INFO', `结构操作「${op}」已暂存到工作副本（${path || '测试计划'}）`)
      await refreshEditorTree()
      await load()
      if (path && op !== 'delete') {
        selectElement(path)
      }
      // 结构变了，**自动重新校验**
      await runDiagnostics()
    } catch (cause) {
      showError(cause)
      pushLog('ERROR', `结构操作「${op}」失败：${(cause as Error).message}`)
    } finally {
      setEditorBusy(false)
    }
  }

  function openRename(node: EditorTreeNode) {
    setRenamePath(String(node.key))
    setRenameValue(node.elemName)
    setRenameOpen(true)
  }

  async function submitRename() {
    if (!renameValue.trim()) {
      message.warning('名称不能为空')
      return
    }
    setRenameOpen(false)
    await runElementOp('rename', renamePath, { name: renameValue.trim() })
  }

  /**
   * 「添加 ▸ **类别** ▸ 元件」子菜单——照 JMeter 的右键菜单口径：
   * 只列出**当前节点种类允许**的元件（如取样器下不给「取样器 / 逻辑控制器」，测试计划下只给
   * 线程(用户) / 配置元件 / 监听器 / 测试片段）。后端插入前会再校验一次，两边同一个口径。
   */
  function addSubMenu(kind: string | null | undefined, targetPath: string): NonNullable<MenuProps['items']> {
    const byCategory = new Map<string, CatalogItem[]>()
    for (const item of catalog) {
      if (kind && !(item.parents ?? []).includes(kind)) {
        continue
      }
      byCategory.set(item.category, [...(byCategory.get(item.category) ?? []), item])
    }
    return [...byCategory.entries()].map(([category, items]) => ({
      key: `cat-${category}`,
      label: category,
      children: items.map((item) => ({
        key: `add-${item.key}`,
        label: item.label,
        onClick: () => void runElementOp('add', targetPath, { key: item.key }),
      })),
    }))
  }

  /** 「插入上级 ▸ 逻辑控制器」——把当前元件（含子树）装进新建的控制器里（JMeter 的「插入上级」）。 */
  function insertParentSubMenu(path: string): NonNullable<MenuProps['items']> {
    return catalog
      .filter((item) => item.category === '逻辑控制器')
      .map((item) => ({
        key: `wrap-${item.key}`,
        label: item.label,
        onClick: () => void runElementOp('insertParent', path, { key: item.key }),
      }))
  }

  /** 右键菜单：按 **JMeter 的结构与文案**——添加▸ / 插入上级▸ / 剪切·复制·粘贴 / 复制副本 / 移除 / 上移·下移 / 启用·禁用。 */
  function elementMenu(node: EditorTreeNode): MenuProps['items'] {
    const path = String(node.key)
    const addChildren = addSubMenu(node.elemKind, path)
    return [
      ...(addChildren.length > 0
        ? [{ key: 'add', icon: <PlusOutlined />, label: '添加', children: addChildren } as const]
        : []),
      // 测试计划（地址 0）之上不能再包一层
      ...(path !== '0'
        ? [{
            key: 'insert-parent', label: '插入上级', disabled: !canManage,
            children: insertParentSubMenu(path),
          } as const]
        : []),
      { type: 'divider' },
      { key: 'cut', label: '剪切', disabled: !canManage, onClick: () => { setClip({ path, cut: true }); message.success('已剪切（到目标元件「粘贴」）') } },
      { key: 'copy', label: '复制', disabled: !canManage, onClick: () => { setClip({ path, cut: false }); message.success('已复制（到目标元件「粘贴」）') } },
      {
        key: 'paste', label: '粘贴', disabled: !canManage || !clip,
        onClick: () => clip && void runElementOp('paste', path, { sourcePath: clip.path, cut: clip.cut }),
      },
      { key: 'duplicate', icon: <CopyOutlined />, label: '复制副本', onClick: () => void runElementOp('duplicate', path) },
      { key: 'remove', icon: <DeleteOutlined />, label: '移除', danger: true, onClick: () => void runElementOp('delete', path) },
      { type: 'divider' },
      { key: 'up', label: '上移', onClick: () => void runElementOp('move', path, { direction: 'up' }) },
      { key: 'down', label: '下移', onClick: () => void runElementOp('move', path, { direction: 'down' }) },
      { type: 'divider' },
      {
        key: 'toggle',
        icon: node.elemEnabled ? <EyeInvisibleOutlined /> : <EyeOutlined />,
        label: node.elemEnabled ? '禁用' : '启用',
        onClick: () => void runElementOp('toggle', path),
      },
      { key: 'rename', icon: <EditOutlined />, label: '重命名', onClick: () => openRename(node) },
    ]
  }

  /** 元件树每一行的样子：图标 + 名称（禁用态划线）+ 类型标签，整行套一个右键菜单 */
  function renderTreeTitle(node: EditorTreeNode): ReactNode {
    const meta = elementIcon(node.elemType)
    return (
      <Dropdown menu={{ items: elementMenu(node) }} trigger={['contextMenu']} disabled={!canManage}>
        <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
          <span style={{ color: meta.color }}>{meta.node}</span>
          <Typography.Text
            style={{
              fontSize: 13,
              textDecoration: node.elemEnabled ? undefined : 'line-through',
              color: node.elemEnabled ? undefined : '#bfbfbf',
            }}
          >
            {node.elemName}
          </Typography.Text>
          {!node.elemEnabled && <Tag style={{ fontSize: 11 }}>已禁用</Tag>}
        </span>
      </Dropdown>
    )
  }

  /** 选中一个元件：把它的属性灌进右侧面板 */

  async function refreshEditorTree() {
    setEditorBusy(true)
    try {
      const tree = (await http.get<JmxNode[]>(`${base}/script-tree`).catch(() => [])) ?? []
      setEditorTree(tree)
      // 首次拿到树时默认**全部展开**；之后用户在「选项」里折叠过就保持他的选择
      setExpandedKeys((prev) => (prev.length > 0 ? prev : collectIds(tree)))
    } finally {
      setEditorBusy(false)
    }
  }

  /** 元件树里全部节点的地址（「全部展开」用；不含叶子也能展开——叶子展开无副作用） */
  function collectIds(nodes: JmxNode[]): string[] {
    return nodes.flatMap((node) => [node.id, ...collectIds(node.children ?? [])])
  }

  /** 当前选中的元件是否有**未保存**的改动（属性面板与树里那一份比） */
  function isElementDirty(): boolean {
    if (!selectedPath) {
      return false
    }
    const node = findNode(editorTree, selectedPath)
    if (!node) {
      return false
    }
    const original = { ...(node.attrs ?? {}) }
    if (JSON.stringify(original) !== JSON.stringify(editorAttrs)) {
      return true
    }
    const originalProps = (node.props ?? []).map((prop) => ({ tag: prop.tag, name: prop.name, value: prop.value }))
    const current = editorProps.map((prop) => ({ tag: prop.tag, name: prop.name, value: prop.value }))
    return JSON.stringify(originalProps) !== JSON.stringify(current)
  }
  /** 「日志查看」里的回滚：回到某一版（回滚是再存一版，历史不删） */
  async function restoreScriptVersion(row: ScriptVersionRow) {
    await http.post(`${base}/script/versions/${row.id}/restore`, {})
    await Promise.all([load(), refreshEditorTree()])
    setVersionHistoryOpen(false)
  }
  /** 选中一个元件：把它的属性灌进右侧面板 */
  function selectElement(path: string) {
    const node = findNode(editorTree, path)
    if (!node) {
      return
    }
    setSelectedPath(path)
    setEditorAttrs({ ...(node.attrs ?? {}) })
    setEditorProps((node.props ?? []).map((prop) => ({ ...prop })))
  }
  /** 改一个元件标量属性（不存在就新建；tag 由 JMeter 风格面板按字段定义给） */
  function changeProp(tag: string, name: string, value: string) {
    setEditorProps((prev) => {
      const index = prev.findIndex((item) => item.name === name)
      if (index < 0) {
        return [...prev, { tag, name, value }]
      }
      return prev.map((item, i) => (i === index ? { ...item, tag, value } : item))
    })
  }

  /** 保存该元件（生成新版本脚本）；地址对不上时后端会拒绝，界面刷新重试即可 */
  async function saveElement() {
    if (!selectedPath) {
      return
    }
    setEditorBusy(true)
    try {
      await http.post(`${base}/script/element`, {
        path: selectedPath, attrs: editorAttrs, props: editorProps,
      })
      message.success('已暂存（点「保存」才成版本）')
      await refreshEditorTree()
      await load()
      selectElement(selectedPath)
      // 保存后**自动重新校验**
      await runDiagnostics()
    } catch (cause) {
      showError(cause)
    } finally {
      setEditorBusy(false)
    }
  }

  /** 编辑器里的「校验」：就是原来的脚本静态检查 */
  async function runDiagnostics() {
    setEditorBusy(true)
    try {
      const result = await http.post<{ ok: boolean; diagnostics: Diagnostic[] }>(`${base}/debug-script`, {})
      const diagnostics = result?.diagnostics ?? []
      setEditorDiagnostics(diagnostics)
      pushLog(diagnostics.length === 0 ? 'INFO' : 'WARN', `脚本校验完成：${diagnostics.length} 条结果`)
      diagnostics.forEach((item) => pushLog(item.level === 'error' ? 'ERROR' : 'WARN', item.message))
    } catch (cause) {
      showError(cause)
      pushLog('ERROR', `脚本校验失败：${(cause as Error).message}`)
    } finally {
      setEditorBusy(false)
    }
  }
  /** 脚本里的线程组名（调试按每组 1 线程 1 迭代登记一次执行）。 */
  function threadGroupNames(nodes: ScriptNode[]): string[] {
    const names: string[] = []
    const walk = (list: ScriptNode[]) => {
      for (const node of list) {
        if (node.type && node.type.includes('ThreadGroup')) {
          names.push(node.name)
        }
        walk(node.children ?? [])
      }
    }
    walk(nodes)
    return names
  }
  /**
   * 「调试」：以**单线程 / 单迭代**跑一遍，只为**在现场看结果**——**不是「运行场景」**（运行归「测试编排」/
   * 测试编排的事）。
   *
   * <p>脚本已由右键结构操作 / 属性保存落库；这里登记一条执行，然后在编辑器内**轮询它的状态与进度**，
   * 到终态取一次报告，把取样器 / 错误明细画在下方的「调试结果」面板里。没有线程组时给出提示，不空跑。</p>
   */
  async function runDebug() {
    // 「调试前自动保存」：把当前还没落的元件改动先存一版，免得调试的是旧脚本
    if (editorPrefs.autoSaveBeforeRun && selectedPath && isElementDirty()) {
      await saveElement()
    }
    // 调试 = **单线程 / 单迭代**跑一遍，只为看结果
    const groups = threadGroupNames(scriptTree).map((name) => ({
      groupName: name, users: 1, mode: 'ITERATION', loops: 1, onError: 'CONTINUE',
    }))
    if (groups.length === 0) {
      message.warning('脚本里没有测试单元，无法调试')
      setLogOpen(true)
      pushLog('WARN', '脚本里没有测试单元，无法调试')
      return
    }
    setEditorBusy(true)
    setDebugReport(null)
    pushLog('INFO', `登记调试运行（单线程 / 单迭代，日志级别 ${logLevel}）…`)
    try {
      const started = await http.post<{ id: number }>(`${base}/start`, {
        groups, parallel: true, onError: 'CONTINUE', note: '脚本编辑器调试（单线程/单迭代）',
      })
      setDebugRun({ id: started?.id, status: 'PENDING' })
      message.success(`已登记调试执行 #${started?.id}——结果实时显示在编辑器里`)
      pushLog('INFO', `已登记调试执行 #${started?.id}——执行机在线即会跑，结果在下方面板实时更新`)
    } catch (cause) {
      showError(cause)
      pushLog('ERROR', `登记调试失败：${(cause as Error).message}`)
    } finally {
      setEditorBusy(false)
    }
  }

  return {
    editorOpen, setEditorOpen, editorTree, setEditorTree, selectedPath, setSelectedPath, editorAttrs, setEditorAttrs,
    editorProps, setEditorProps, editorDiagnostics, setEditorDiagnostics, editorPrefs, editorDark, palette,
    expandedKeys, setExpandedKeys, versionHistoryOpen, setVersionHistoryOpen, treeWidth, setTreeWidth, resizing, setResizing,
    resizeStart, editorBusy, setEditorBusy, catalog, setCatalog, renameOpen, setRenameOpen, renamePath, setRenamePath,
    renameValue, setRenameValue, clip, setClip, checkOpen, setCheckOpen, checkItems, setCheckItems, checkBusy, setCheckBusy,
    editorLog, setEditorLog, logOpen, setLogOpen, logLevel, setLogLevel, logHeight, setLogHeight, logResizeRef, logResizing, setLogResizing,
    fnHelperOpen, setFnHelperOpen, debugRun, setDebugRun, debugReport, setDebugReport,
    pushLog, logRank, openChecklist, saveChecklist, openScriptEditor, loadCatalog, runElementOp, openRename, submitRename,
    addSubMenu, insertParentSubMenu, elementMenu, renderTreeTitle, refreshEditorTree, collectIds, isElementDirty,
    restoreScriptVersion, selectElement, changeProp, saveElement, runDiagnostics, threadGroupNames, runDebug, loadDebugReport, stopDebug,
  }
}

