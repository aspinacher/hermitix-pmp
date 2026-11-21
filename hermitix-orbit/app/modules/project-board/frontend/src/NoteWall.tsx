import { useCallback, useEffect, useMemo, useState } from 'react'
import { AutoComplete, Button, Card, Empty, Input, Modal, Popconfirm, Select, Space, Table, Tag, Tooltip, Typography, message } from 'antd'
import {
  AppstoreOutlined, ArrowLeftOutlined, ClearOutlined, DeleteOutlined, FullscreenExitOutlined,
  FullscreenOutlined, GroupOutlined, PlusOutlined, SearchOutlined, UndoOutlined,
} from '@ant-design/icons'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import NoteCanvas, { DEFAULT_PALETTE, parsePalette, type CanvasNote, type PaletteEntry, type Stroke } from './NoteCanvas'
import NotePaletteEditor, { hasCustomPalette, loadPalette, nextColor, savePalette } from './NotePalette'
import { NoteMarkdownEditor } from './NoteMarkdown'
import { showError } from '@hermitix-orbit/plugin-ui'

/**
 * **便签墙**（路由 `/wall`）——**两级视图 + 统一列表**：
 *
 * <ul>
 *   <li><b>列表页</b>：把**当前项目下、用户能看到的便签墙**列在**一个表格**里——个人的墙与
 *       当前工作类型的墙（团队共享）都在里面，用**标签**区分归属（个人 / 当前类型名）；
 *       不再按「个人 / 当前类型 / 当前项目」拆三个页签——用户心智是「先挑一个墙」，不是
 *       「先挑一个作用域」。每行带 便签数 / 更新时间，可按名称搜索；**按归属筛选走「归属」列头
 *       的漏斗**（不另放一个页头控件，筛选跟着它筛的那一列走）；点一个墙进**画布页**；</li>
 *   <li><b>画布页</b>：一次只看一个墙（个人墙、当前类型墙都可写）。</li>
 * </ul>
 *
 * <p>数据来源：个人墙 `GET /api/v1/me/note-canvases`（note 插件；便签在 `/api/v1/me/notes?canvas=`，
 * 坐标存 `note_pos`）、当前类型的墙 `GET /api/v1/canvases`（project-board；`pm_canvas`，便签在
 * `/api/v1/notes?canvas=`）。**新建墙**时选归属（个人 / 当前工作类型）。</p>
 *
 * <p>「当前类型」的墙支持**手绘**（画笔 / 橡皮，笔迹存 `pm_canvas_draw`，画在便签下层）。</p>
 *
 * <p>**删除交互**：**不带确认弹窗**——删除立即生效，底部弹**撤销条**（Gmail 式，约 6 秒后消失），
 * 误删点「撤销」原样恢复（后端软删 + restore 接口）。没有长按删除手势（左键长按与拖动冲突、
 * 右键长按易误触）——右键单击 = 换色，拖动 = 移动，都安全。</p>
 */
/** 墙的**作用域归属**（合并列表里的每一行都标着它，决定用哪套接口读写） */
type Scope = 'personal' | 'type'
/** 一个便签墙：列表页的一行 / 画布页的一屏 */
interface Wall {
  /** 便签墙 id（个人与类型级是两张表，id 可能撞；用 scope+id 复合寻址） */
  key: string
  id: number
  scope: Scope
  name: string
  /** 所属工作类型（个人墙为空；类型墙必有） */
  workType?: string
  /** 墙里的便签数（列表接口带出，软删的不算） */
  noteCount?: number
  /** 创建时间 / 上次改动时间（列表接口带出） */
  createTime?: string
  updateTime?: string
}

/** 工作类型码 → 中文名。 */
const WORK_TYPE_NAME: Record<string, string> = {
  functional: '功能', performance: '性能', automation: '自动化', security: '安全', frontend: '前端',
  chaos: '混沌', replay: '流量回放', precise: '精准',
}

/** 便签接口：个人走 note 插件；类型级走 project-board。 */
function notesApi(scope: Scope): string {
  return scope === 'personal' ? '/api/v1/me/notes' : '/api/v1/notes'
}

/** 便签墙接口前缀：个人是 note 插件的 `/me/note-canvases`；类型级是 project-board 的 `/canvases`。 */
function canvasesApi(scope: Scope): string {
  return scope === 'personal' ? '/api/v1/me/note-canvases' : '/api/v1/canvases'
}

/** 撤销条停留时长（毫秒）：足够看清发生了什么、又不会久到让人忘了它在那儿。 */
const UNDO_MS = 6000

/**
 * 分组折叠状态与分组栏开关都是**视图态**（H-2），本机按画布记忆——键含 `scope+id`，各墙互不影响。
 * 折叠只影响「看得见哪些」，不动数据。
 */
function groupsKey(scope: Scope, id: number): string { return `hermitix-orbit.wall.groups.${scope}-${id}` }
function groupBarKey(scope: Scope, id: number): string { return `hermitix-orbit.wall.groupbar.${scope}-${id}` }

function loadCollapsed(scope: Scope, id: number): string[] {
  try {
    const parsed = JSON.parse(localStorage.getItem(groupsKey(scope, id)) ?? '[]')
    return Array.isArray(parsed) ? parsed.filter((item) => typeof item === 'string') : []
  } catch {
    return []
  }
}

function saveCollapsed(scope: Scope, id: number, tags: string[]): void {
  try {
    localStorage.setItem(groupsKey(scope, id), JSON.stringify(tags))
  } catch {
    // 隐私模式下写入失败：折叠态不记忆也不影响本次使用
  }
}

function loadGroupBar(scope: Scope, id: number): boolean {
  try {
    return localStorage.getItem(groupBarKey(scope, id)) === '1'
  } catch {
    return false
  }
}

function saveGroupBar(scope: Scope, id: number, on: boolean): void {
  try {
    localStorage.setItem(groupBarKey(scope, id), on ? '1' : '0')
  } catch {
    // 同上：写不进去就算了
  }
}

/** 一次**可撤销删除**的凭据：删掉的便签快照（恢复时用来回填）+ 撤销调用 + 定时器。 */
interface UndoEntry {
  scope: Scope
  notes: CanvasNote[]
  timer: number
}

export default function NoteWall({ http, hasPermission, workType }: PluginPageProps) {
  /** 权限：个人看 `note:view` + `note:create/edit/delete`；当前类型看 `board:view`/`todo:create`/`todo:delete`。 */
  const canPersonal = hasPermission('note:view')
  const canCreatePersonal = hasPermission('note:create')
  const canEditPersonal = hasPermission('note:edit')
  const canDeletePersonal = hasPermission('note:delete')
  /** 个人墙「能改」（新建 / 移动 / 打标签）＝ 新建 或 编辑。 */
  const canManagePersonal = canCreatePersonal || canEditPersonal
  const canManageType = hasPermission('todo:create')
  const canDeleteType = hasPermission('todo:delete')
  /** 两级视图：列表（挑墙）↔ 画布（看一个墙） */
  const [view, setView] = useState<'list' | 'canvas'>('list')
  /** 墙列表的搜索关键字（按名称） */
  const [wallKeyword, setWallKeyword] = useState('')
  /** 统一墙列表（个人 + 各类型，合并后排序） */
  const [walls, setWalls] = useState<Wall[]>([])
  /** 当前打开的墙（scope+id 复合寻址） */
  const [current, setCurrent] = useState<Wall | null>(null)
  /** 当前墙里的便签 */
  const [notes, setNotes] = useState<CanvasNote[]>([])
  const [loading, setLoading] = useState(false)
  /** 当前墙（类型级）的**手绘层**（个人墙不支持手绘——note 插件没有笔迹接口） */
  const [strokes, setStrokes] = useState<Stroke[]>([])
  /** 便签调色板：本机自定义优先（localStorage），否则用系统配置那一套 */
  const [palette, setPalette] = useState<PaletteEntry[]>(() => loadPalette(DEFAULT_PALETTE))
  const [systemPalette, setSystemPalette] = useState<PaletteEntry[]>(DEFAULT_PALETTE)
  /** 批量（选择）模式与已选项 id。 */
  const [selectMode, setSelectMode] = useState(false)
  const [selected, setSelected] = useState<number[]>([])
  /** 「一键整理」信号：每次点按钮加一，NoteCanvas 收到即摆整齐（见其 tidySignal） */
  const [tidy, setTidy] = useState(0)
  /** 全屏：整页铺满视口；Esc 退出 */
  const [fullscreen, setFullscreen] = useState(false)
  /** 正在编辑正文的便签。 */
  const [editing, setEditing] = useState<CanvasNote | null>(null)
  const [editDraft, setEditDraft] = useState('')
  /** 检索关键字：画布上命中的不淡化、未命中的淡化。 */
  const [keyword, setKeyword] = useState('')
  /** 分组（H-2）：当前画布的**已折叠分组**与**分组栏开关**——都是视图态，本机按画布记忆。 */
  const [collapsedTags, setCollapsedTags] = useState<string[]>([])
  const [groupBar, setGroupBar] = useState(false)
  /** 编辑弹层里的分组标签输入（空 = 未分组）。 */
  const [editTag, setEditTag] = useState('')
  /** **撤销条**（删除交互的核心）：最近一次删除的凭据；非空即显示「已删 N 张 · 撤销」。 */
  const [undo, setUndo] = useState<UndoEntry | null>(null)

  // 调色板：基础配置 `note.colors`（未配置用内置）；**本机自定义过就不覆盖**
  useEffect(() => {
    http.get<Record<string, string>>('/api/v1/system/config')
      .then((config) => {
        const system = parsePalette(config?.['note.colors'])
        setSystemPalette(system)
        if (!hasCustomPalette()) {
          setPalette(system)
        }
      })
      .catch(() => undefined)
  }, [http])

  /** 工具栏改了颜色列表：只存**本机**；「恢复默认」清掉自定义 */
  function changePalette(list: PaletteEntry[]) {
    setPalette(list)
    savePalette(list === systemPalette ? null : list)
  }

  /** 便签**右键单击**：按调色板顺序换到下一个颜色（循环） */
  function cycleNoteColor(note: CanvasNote) {
    if (!current) {
      return
    }
    const next = nextColor(palette, note.color)
    if (next) {
      void updateNote(note, { color: next.token })
    }
  }

  /**
   * 拉**统一墙列表**：个人墙（note 插件）+ **当前工作类型**的墙（project-board），
   * 并发取回后合并成一张表——不再拆三个页签，归属用行上的**标签**区分。
   * （其它工作类型的墙是跨工作空间数据，要平台级聚合接口才有；那是 V2 项，见类注释。）
   */
  const loadWalls = useCallback(async () => {
    const requests: Promise<Wall[]>[] = []
    if (canPersonal) {
      requests.push(http.get<{ id: number; name: string; noteCount?: number; createTime?: string; updateTime?: string }[]>(
        '/api/v1/me/note-canvases').then((rows) => (rows ?? []).map((row) => ({
        key: `personal-${row.id}`, id: row.id, scope: 'personal' as const,
        name: row.name, noteCount: row.noteCount, createTime: row.createTime, updateTime: row.updateTime,
      }))).catch(() => []))
    }
    requests.push(http.get<{ id: number; name: string; workType?: string; noteCount?: number; createTime?: string; updateTime?: string }[]>(
      '/api/v1/canvases').then((rows) => (rows ?? []).map((row) => ({
      key: `type-${row.id}`, id: row.id, scope: 'type' as const,
      name: row.name, workType: row.workType, noteCount: row.noteCount, createTime: row.createTime, updateTime: row.updateTime,
    }))).catch(() => []))
    const groups = await Promise.all(requests)
    // 排序：个人在前，类型墙按名称；同名墙靠 key 区分
    setWalls([...groups[0], ...groups[1]])
  }, [http, canPersonal])

  /** 打开一个墙：取它的便签（+ 类型级的笔迹） */
  const openWall = useCallback(async (wall: Wall) => {
    setCurrent(wall)
    setView('canvas')
    setSelectMode(false)
    setSelected([])
    setKeyword('')
    // 分组（H-2）是每块画布各自的视图态：进来时按画布取回本机记忆
    setCollapsedTags(loadCollapsed(wall.scope, wall.id))
    setGroupBar(loadGroupBar(wall.scope, wall.id))
    setLoading(true)
    try {
      const rows = await http.get<CanvasNote[]>(notesApi(wall.scope),
        wall.scope === 'personal' ? { canvas: wall.id } : { canvas: wall.id })
      setNotes(rows ?? [])
      if (wall.scope === 'type') {
        http.get<{ strokes: Stroke[] }>(`${canvasesApi('type')}/${wall.id}/strokes`)
          .then((res) => setStrokes(res?.strokes ?? []))
          .catch(() => setStrokes([]))
      } else {
        setStrokes([])
      }
    } catch {
      setNotes([])
      setStrokes([])
    } finally {
      setLoading(false)
    }
  }, [http])

  /** 当前墙的便签写完后刷新（不改视图状态） */
  const reloadNotes = useCallback(async () => {
    if (!current) {
      return
    }
    setNotes((await http.get<CanvasNote[]>(notesApi(current.scope), { canvas: current.id })
      .catch(() => [] as CanvasNote[])) ?? [])
  }, [http, current])

  useEffect(() => { if (view === 'list') { void loadWalls() } }, [view, loadWalls])
  // 切视图 / 墙时清掉撤销条（撤销条只对当前画布语境有意义）
  useEffect(() => { setUndo(null) }, [view, current])
  // 折叠态 / 分组栏开关变化时按画布写回本机——下次进同一块画布即恢复
  useEffect(() => { if (current) { saveCollapsed(current.scope, current.id, collapsedTags) } }, [collapsedTags, current])
  useEffect(() => { if (current) { saveGroupBar(current.scope, current.id, groupBar) } }, [groupBar, current])

  /** 手绘层持久化（画完一笔 / 擦掉 / 撤销）：整层替换 */
  async function saveStrokes(next: Stroke[]) {
    setStrokes(next)
    if (!current || current.scope !== 'type') {
      return
    }
    try {
      await http.put(`${canvasesApi('type')}/${current.id}/strokes`, { strokes: next })
    } catch (cause) {
      showError(cause)
    }
  }

  // 全屏时按 Esc 退出
  useEffect(() => {
    if (!fullscreen) {
      return
    }
    const onKey = (event: KeyboardEvent) => { if (event.key === 'Escape') { setFullscreen(false) } }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [fullscreen])

  function fail(cause: unknown) {
    showError(cause)
  }

  // ── 落位 / 缩放：把新坐标与大小写回各自的接口 ──
  async function saveBox(id: number, box: { x: number; y: number; w: number; h: number }) {
    if (!current) {
      return
    }
    try {
      const path = current.scope === 'personal'
        ? `${notesApi('personal')}/${id}/box`
        : `/api/v1/notes/${id}/position`
      await http.put(path, box)
    } catch (cause) {
      fail(cause)
    }
  }

  // ── 新建：在画布落点处放一张空便签（落到当前墙） ──
  async function createNote(point: { x: number; y: number }) {
    if (!current) {
      return
    }
    try {
      await http.post(notesApi(current.scope), {
        content: '新便签', color: palette[0]?.token ?? 'yellow', ...point, canvasId: current.id,
      })
      await reloadNotes()
      // 列表里的便签数也跟着变（回列表时重新拉）
      await loadWalls()
    } catch (cause) {
      fail(cause)
    }
  }

  /** 改正文 / 颜色 / 分组标签（H-2）。前两者走便签更新接口（要求正文非空）；标签走独立扩展表接口。 */
  async function updateNote(note: CanvasNote, patch: { content?: string; color?: string; tag?: string }) {
    if (!current) {
      return
    }
    const content = patch.content ?? note.content
    const color = patch.color ?? note.color
    if (!content.trim()) {
      message.warning('便签内容不能为空')
      return
    }
    try {
      await http.put(`${notesApi(current.scope)}/${note.id}`, { content, color })
      if (patch.tag !== undefined && patch.tag.trim() !== (note.tag ?? '')) {
        await http.put(`${notesApi(current.scope)}/${note.id}/tag`, { tag: patch.tag.trim() })
      }
      await reloadNotes()
    } catch (cause) {
      fail(cause)
    }
  }


  /** 撤销条上的「撤销」：恢复接口 + 本地放回。 */
  async function undoDelete() {
    if (!undo) {
      return
    }
    const entry = undo
    window.clearTimeout(entry.timer)
    setUndo(null)
    try {
      await Promise.all(entry.notes.map((note) => http.post(`${notesApi(entry.scope)}/${note.id}/restore`, {})))
      setNotes((prev) => [...entry.notes, ...prev.filter((item) => !entry.notes.some((n) => n.id === item.id))])
      message.success(`已恢复 ${entry.notes.length} 张便签`)
    } catch (cause) {
      fail(cause)
    }
  }

  /** 批量删除：逐个删已选项，同样走撤销条（一次撤销恢复整批）。 */
  function deleteSelected() {
    if (!current) {
      return
    }
    const ids = selected
    if (ids.length === 0) {
      message.warning('先勾选要删除的便签')
      return
    }
    const scope = current.scope
    const snapshot = notes.filter((item) => ids.includes(item.id))
    const previous = undo
    if (previous) {
      window.clearTimeout(previous.timer)
    }
    setNotes((prev) => prev.filter((item) => !ids.includes(item.id)))
    setSelected([])
    setSelectMode(false)
    void (async () => {
      try {
        await http.post(`${notesApi(scope)}/batch-delete`, { ids })
        // 6 秒后自动消失（用首张便签 id 作标记：期间换了别的删除/画布就不管这条了）
        const marker = snapshot[0]?.id
        const timer = window.setTimeout(
          () => setUndo((entry) => (entry?.notes[0]?.id === marker ? null : entry)), UNDO_MS)
        setUndo({ scope, notes: snapshot, timer })
      } catch (cause) {
        fail(cause)
      }
    })()
    void previous
  }

  /** 一键清空（当前墙）：**保留确认弹窗**——批量最大档、无单条撤销语义。 */
  function confirmClear() {
    if (!current) {
      return
    }
    const scope = current.scope
    Modal.confirm({
      title: '清空便签',
      content: `清空当前便签墙「${current.name}」里的全部便签？`,
      okText: '清空',
      okButtonProps: { danger: true },
      cancelText: '取消',
      onOk: async () => {
        try {
          await http.del(`${notesApi(scope)}?canvas=${current.id}`)
          message.success('已清空')
          setSelected([])
          setSelectMode(false)
          await reloadNotes()
        } catch (cause) {
          fail(cause)
        }
      },
    })
  }

  // ── 便签墙增删改 ──
  /** 新建墙：选归属（个人 / 当前工作类型）——一个弹层里两个必选 */
  function createWall() {
    let name = ''
    let owner: Scope = canManageType ? 'type' : 'personal'
    Modal.confirm({
      title: '新建便签墙',
      content: (
        <Space orientation="vertical" size={10} style={{ display: 'flex' }}>
          <Input placeholder="名称，如：发版计划 / 需求梳理" onChange={(event) => { name = event.target.value }} />
          <Select
            defaultValue={owner}
            style={{ width: 220 }}
            options={[
              ...(canManagePersonal ? [{ value: 'personal', label: '个人（只有我能看）' }] : []),
              ...(canManageType ? [{ value: 'type', label: '当前工作类型（团队共享）' }] : []),
            ]}
            onChange={(value) => { owner = value as Scope }}
          />
        </Space>
      ),
      okText: '创建', cancelText: '取消',
      onOk: async () => {
        if (!name.trim()) {
          message.warning('请填名称')
          return
        }
        try {
          const created = await http.post<Wall>(canvasesApi(owner), { name: name.trim() })
          await loadWalls()
          if (created?.id) {
            await openWall({
              key: `${owner}-${created.id}`, id: created.id, scope: owner,
              name: name.trim(), noteCount: 0,
            })
          }
        } catch (cause) {
          fail(cause)
        }
      },
    })
  }

  /** 重命名（列表页每行的「重命名」） */
  function renameWall(row: Wall) {
    let name = row.name
    Modal.confirm({
      title: '重命名便签墙',
      content: <Input defaultValue={row.name} onChange={(event) => { name = event.target.value }} />,
      okText: '保存', cancelText: '取消',
      onOk: async () => {
        if (!name.trim() || name.trim() === row.name) {
          return
        }
        try {
          await http.put(`${canvasesApi(row.scope)}/${row.id}`, { name: name.trim() })
          await loadWalls()
        } catch (cause) {
          fail(cause)
        }
      },
    })
  }

  /** 删除（列表页每行的「删除」；Popconfirm 已确认）。开着的墙被删时退回列表 */
  async function removeWall(row: Wall) {
    try {
      await http.del(`${canvasesApi(row.scope)}/${row.id}`)
      if (current?.key === row.key) {
        setCurrent(null)
        setView('list')
      }
      await loadWalls()
    } catch (cause) {
      fail(cause)
    }
  }

  function toggleSelect(id: number) {
    setSelected((prev) => (prev.includes(id) ? prev.filter((item) => item !== id) : [...prev, id]))
  }

  /** 折叠 / 展开一个分组（空串 = 未分组，H-2）。 */
  function toggleTag(tag: string) {
    setCollapsedTags((prev) => (prev.includes(tag) ? prev.filter((item) => item !== tag) : [...prev, tag]))
  }

  /** 全部展开：清空折叠集合。 */
  function expandAllTags() {
    setCollapsedTags([])
  }

  /** 全部折叠：把当前画布上出现的所有分组一次折起。 */
  function collapseAllTags() {
    setCollapsedTags([...new Set(notes.map((note) => note.tag ?? ''))])
  }

  /** 编辑弹层里可选的已有分组标签（去重、去空）。 */
  const tagOptions = useMemo(
    () => [...new Set(notes.map((note) => note.tag ?? '').filter(Boolean))], [notes])

  /** 当前墙能否改：个人墙看 `note:create`/`note:edit`；当前类型的墙看 `todo:create`。 */
  const manage = current
    ? (current.scope === 'personal' ? canManagePersonal : canManageType)
    : false
  /** 批量删除：工作类型级看 `todo:delete`；个人看 `note:delete`。 */
  const canDelete = current ? (current.scope === 'personal' ? canDeletePersonal : canDeleteType) : false
  /** 检索命中集合（null = 未检索）：空关键字不淡化任何便签 */
  const matchIds = useMemo(() => {
    const key = keyword.trim().toLowerCase()
    return key
      ? notes.filter((note) => (note.content ?? '').toLowerCase().includes(key)).map((note) => note.id)
      : null
  }, [notes, keyword])
  /** 墙列表（按名称过滤后）——**归属**那一维交给表格列头筛选（antd 自己过滤，见列定义） */
  const visibleWalls = useMemo(() => {
    const key = wallKeyword.trim().toLowerCase()
    return walls.filter((wall) => !key || (wall.name ?? '').toLowerCase().includes(key))
  }, [walls, wallKeyword])

  return (
    <div
      className="hermitix-orbit-wall"
      style={fullscreen
      ? { position: 'fixed', inset: 0, zIndex: 1000, background: '#fff', padding: 12, display: 'flex', flexDirection: 'column' }
      : { display: 'flex', flexDirection: 'column', flex: 1, minHeight: 0 }}
    >
      <div style={{
        display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 8,
        gap: 8, flexWrap: 'wrap',
      }}>
        {view === 'canvas' ? (
          <Space size={8} wrap>
            <Button size="small" icon={<ArrowLeftOutlined />} onClick={() => { setCurrent(null); setView('list') }}>
              墙列表
            </Button>
            <Typography.Text strong style={{ fontSize: 15 }}>{current?.name}</Typography.Text>
            {current?.scope === 'personal'
              ? <Tag color="blue">个人</Tag>
              : <Tag color="purple">{WORK_TYPE_NAME[current?.workType ?? ''] ?? current?.workType}</Tag>}
          </Space>
        ) : (
          <Typography.Text strong style={{ fontSize: 15 }}>便签墙</Typography.Text>
        )}
        {view === 'canvas' ? (
          <Space wrap style={{ justifyContent: 'flex-end' }}>
            {manage && notes.length > 0 && !selectMode && (
              <Button icon={<AppstoreOutlined />} onClick={() => setTidy((n) => n + 1)}>整理</Button>
            )}
            {manage && canDelete && notes.length > 0 && !selectMode && (
              <Button onClick={() => { setSelectMode(true); setSelected([]) }}>批量删除</Button>
            )}
            {manage && notes.length > 0 && !selectMode && (
              <Button danger icon={<ClearOutlined />} onClick={confirmClear}>清空</Button>
            )}
            {manage && selectMode && (
              <>
                <Typography.Text type="secondary">已选 {selected.length} 张</Typography.Text>
                <Button onClick={() => setSelected(notes.map((item) => item.id))}>全选</Button>
                <Button danger icon={<DeleteOutlined />} onClick={deleteSelected}>删除选中</Button>
                <Button onClick={() => { setSelectMode(false); setSelected([]) }}>取消</Button>
              </>
            )}
            {manage && !selectMode && (
              <NotePaletteEditor palette={palette} systemPalette={systemPalette} onChange={changePalette} />
            )}
            {manage && !selectMode && (
              <Button type="primary" icon={<PlusOutlined />} onClick={() => void createNote({ x: 60, y: 60 })}>新建便签</Button>
            )}
            {/* 分组（H-2）：显隐左侧分组栏——纯视图，所有人可用（不受 manage 限制） */}
            <Tooltip title={groupBar ? '隐藏分组栏' : '按标签分组 / 折叠'}>
              <Button icon={<GroupOutlined />} type={groupBar ? 'primary' : 'default'}
                onClick={() => setGroupBar((value) => !value)}>分组</Button>
            </Tooltip>
            {/* 检索：命中便签在画布上不淡化、未命中的淡化 */}
            <Input
              allowClear
              size="small"
              prefix={<SearchOutlined />}
              placeholder="搜索便签内容"
              value={keyword}
              onChange={(event) => setKeyword(event.target.value)}
              style={{ width: 170 }}
            />
            {matchIds !== null && (
              <Typography.Text type="warning" style={{ fontSize: 12 }}>命中 {matchIds.length} 张</Typography.Text>
            )}
            {/* 全屏：整页铺满视口 */}
            <Tooltip title={fullscreen ? '退出全屏' : '全屏'}>
              <Button
                icon={fullscreen ? <FullscreenExitOutlined /> : <FullscreenOutlined />}
                onClick={() => setFullscreen((value) => !value)}
              />
            </Tooltip>
          </Space>
        ) : (
          <Space wrap style={{ justifyContent: 'flex-end' }}>
            <Input
              allowClear
              size="small"
              prefix={<SearchOutlined />}
              placeholder="搜索便签墙名称"
              value={wallKeyword}
              onChange={(event) => setWallKeyword(event.target.value)}
              style={{ width: 200 }}
            />
            {(canManagePersonal || canManageType) && (
              <Button type="primary" icon={<PlusOutlined />} onClick={createWall}>新建便签墙</Button>
            )}
          </Space>
        )}
      </div>

      {/* ── 两级视图：先挑墙（统一列表），再进墙（画布）——一次只渲染一个墙 ── */}
      {view === 'list' ? (
        <Card size="small" styles={{ body: { padding: 0 } }}>
          <Table
            rowKey="key" size="small"
            dataSource={visibleWalls}
            pagination={visibleWalls.length > 20 ? { pageSize: 20, showSizeChanger: false } : false}
            onRow={(row) => ({ onClick: () => void openWall(row), style: { cursor: 'pointer' } })}
            columns={[
              {
                title: '便签墙', dataIndex: 'name',
                render: (name: string) => <Typography.Text strong>{name}</Typography.Text>,
              },
              {
                title: '归属', dataIndex: 'scope', width: 110,
                sorter: (a, b) => (a.workType ?? '').localeCompare(b.workType ?? ''),
                // 归属筛选**并进列头**（漏斗图标）——原先在页头单独放一个 Segmented 与标题并排，
                // 看着像个外挂控件；而筛选本就该跟着它筛的那一列走，故收进列头。
                // 「全部」= 未筛选（漏斗里的「重置」即回到全部），所以不在选项里单列一项。
                // 过滤交给 antd（onFilter）自己管，页面上不再另存一份筛选状态——两处各存一份
                // 很容易对不上（受控 filteredValue 忘了配 onFilter 就是「点了没反应」）。
                filters: [
                  ...(canPersonal ? [{ text: '个人', value: 'personal' }] : []),
                  { text: WORK_TYPE_NAME[workType ?? ''] ?? '当前类型', value: 'type' },
                ],
                filterMultiple: false,
                onFilter: (value, row) => row.scope === value,
                render: (_: unknown, row) => (row.scope === 'personal'
                  ? <Tag color="blue">个人</Tag>
                  : <Tag color="purple">{WORK_TYPE_NAME[row.workType ?? ''] ?? row.workType}</Tag>),
              },
              {
                title: '便签数', dataIndex: 'noteCount', width: 100, align: 'right',
                sorter: (a, b) => (a.noteCount ?? 0) - (b.noteCount ?? 0),
                render: (value?: number) => (value
                  ? value
                  : <Typography.Text type="secondary">空</Typography.Text>),
              },
              {
                title: '创建时间', dataIndex: 'createTime', width: 170,
                sorter: (a, b) => (a.createTime ?? '').localeCompare(b.createTime ?? ''),
                render: (value?: string) => value || '—',
              },
              {
                title: '更新时间', dataIndex: 'updateTime', width: 170, defaultSortOrder: 'descend',
                sorter: (a, b) => (a.updateTime ?? '').localeCompare(b.updateTime ?? ''),
                render: (value?: string) => value || '—',
              },
              {
                title: '', key: 'actions', width: 190,
                render: (_: unknown, row) => {
                  const canManageWall = row.scope === 'personal' ? canManagePersonal : canManageType
                  return (
                    <Space size={4} onClick={(event) => event.stopPropagation()}>
                      {canManageWall && (
                        <Button type="link" size="small" onClick={() => renameWall(row)}>重命名</Button>
                      )}
                      {canManageWall && (
                        <Popconfirm title={`删除「${row.name}」？里面的便签会一并删除。`}
                          okButtonProps={{ className: 'hermitix-orbit-wall-delete-ok' }}
                          onConfirm={() => void removeWall(row)}>
                          <Button type="link" size="small" danger>删除</Button>
                        </Popconfirm>
                      )}
                      <Button type="link" size="small" onClick={() => void openWall(row)}>
                        打开
                      </Button>
                    </Space>
                  )
                },
              },
            ]}
            locale={{ emptyText: (
              <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} style={{ padding: 24 }}
                description={wallKeyword.trim() ? '没有匹配的便签墙' : '还没有便签墙——右上角「新建便签墙」'} />
            ) }}
          />
        </Card>
      ) : current && (
        <NoteCanvas
          notes={notes}
          canManage={manage}
          loading={loading}
          palette={palette}
          selectMode={selectMode}
          selectedIds={selected}
          onToggleSelect={toggleSelect}
          tidySignal={tidy}
          strokes={current.scope === 'type' ? strokes : undefined}
          onStrokes={current.scope === 'type' && manage ? (next) => void saveStrokes(next) : undefined}
          onBox={(id, box) => void saveBox(id, box)}
          onEdit={(note) => { setEditing(note); setEditDraft(note.content); setEditTag(note.tag ?? '') }}
          onCycleColor={cycleNoteColor}
          onCanvasCreate={manage ? (point) => void createNote(point) : undefined}
          matchIds={matchIds}
          groupBar={groupBar}
          collapsedTags={collapsedTags}
          onToggleTag={toggleTag}
          onExpandAllTags={expandAllTags}
          onCollapseAllTags={collapseAllTags}
        />
      )}

      {/* **撤销条**（删除交互的核心）：删除不弹确认框，误删在这里一键恢复；6 秒后自动消失 */}
      {undo && undo.notes.length > 0 && (
        <div
          className="hermitix-orbit-undo-bar"
          style={{
            position: 'fixed', left: '50%', bottom: 28, transform: 'translateX(-50%)', zIndex: 1100,
            display: 'flex', alignItems: 'center', gap: 12,
            background: 'rgba(20,20,20,0.92)', color: '#fff', borderRadius: 8, padding: '8px 16px',
            boxShadow: '0 4px 16px rgba(0,0,0,0.25)',
          }}
        >
          <Typography.Text style={{ color: '#fff', fontSize: 13 }}>
            已删除 {undo.notes.length} 张便签
          </Typography.Text>
          <Button size="small" type="primary" ghost icon={<UndoOutlined />} onClick={() => void undoDelete()}>
            撤销
          </Button>
        </div>
      )}

      <Modal
        title="编辑便签"
        open={Boolean(editing)}
        onCancel={() => setEditing(null)}
        onOk={() => {
          if (editing) {
            void updateNote(editing, { content: editDraft.trim() || '（空）', tag: editTag })
            setEditing(null)
          }
        }}
        okText="保存"
        cancelText="取消"
        width={900}
        destroyOnHidden
      >
        {/* 便签正文按 Markdown 编辑（ByteMD）：支持标题 / 列表 / 代码块 / 表格等 */}
        <NoteMarkdownEditor value={editDraft} onChange={setEditDraft} />
        <div style={{ marginTop: 8 }}>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>分组标签（留空 = 未分组）</Typography.Text>
          <AutoComplete
            value={editTag}
            onChange={(value) => setEditTag(value ?? '')}
            options={tagOptions.map((value) => ({ value }))}
            placeholder="输入或选已有标签，如：待办 / 风险"
            allowClear
            style={{ width: '100%', marginTop: 4 }}
          />
        </div>
      </Modal>
    </div>
  )
}
